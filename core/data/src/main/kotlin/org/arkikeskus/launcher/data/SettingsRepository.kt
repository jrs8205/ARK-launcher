package org.arkikeskus.launcher.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.arkikeskus.launcher.data.profile.HomeProfileKeys
import org.arkikeskus.launcher.data.profile.ProfiledPreferences
import org.arkikeskus.launcher.model.CustomIcon
import org.arkikeskus.launcher.data.search.RawContact
import org.arkikeskus.launcher.model.HomeProfile
import org.arkikeskus.launcher.model.IconShape
import org.arkikeskus.launcher.model.ClockDateFormat
import org.arkikeskus.launcher.model.LauncherSettings
import org.arkikeskus.launcher.model.DockDrawerButton
import org.arkikeskus.launcher.model.WallpaperLook
import javax.inject.Inject
import javax.inject.Singleton

/** A person the user pinned to the people widget: a quiet tile that stays put between messages.
 *  [key] is [PeopleGrouping.personKey] of [name]; the contact fields are what a lookup found when
 *  the pin was made (blank when the person isn't in the contacts, or contacts aren't allowed). */
data class PinnedPerson(
    val key: String,
    val name: String,
    val lookupUri: String = "",
    val number: String = "",
    val photoUri: String = "",
)

/** A folder shown in the app drawer: a stable [id], a [name], and the keys of its member apps. */
data class DrawerFolder(val id: Long, val name: String, val appKeys: List<String>)

/** How a folder's own icon is filed in [SettingsRepository.folderIcons]: home folders by their row
 *  id, drawer folders by theirs — both ids survive a backup and restore. */
object FolderIconKey {
    fun home(id: Long) = "home:$id"
    fun drawer(id: Long) = "drawer:$id"
    fun isDrawer(key: String) = key.startsWith("drawer:")
}

/** How a pinned shortcut's own icon is filed in [SettingsRepository.shortcutIcons] (issue #23): by the
 *  shortcut's identity -- package, shortcut id, user -- which a backup carries like an app's key. */
object ShortcutIconKey {
    fun of(packageName: String, shortcutId: String, userSerial: Long) = "$packageName/$shortcutId/$userSerial"
}

/** The folders' own icons ([FolderIconKey] -> icon) of the home profile [homeProfileId], and that profile's app
 *  drawer folders ([drawerFolders]): what is stored about folders, from one reading, with whose it is. A
 *  drawer folder's id says nothing outside its profile (a copy of a profile has folders with the same ids). */
data class HomeFolderIcons(
    val homeProfileId: Long,
    val icons: Map<String, CustomIcon>,
    val drawerFolders: List<DrawerFolder> = emptyList(),
)

/** The profile an export will write and its last file export (epoch ms, 0 = never).
 * [profileName] is null for a single profile, or the stored name (possibly empty) with several. */
data class LastBackup(val homeProfileId: Long, val timeMs: Long, val profileName: String?)

/** The grid of one home profile: its home screen's columns and rows and its dock's columns. */
data class HomeProfileGrid(val homeColumns: Int, val homeRows: Int, val dockColumns: Int)

/**
 * Reads/writes launcher preferences. The [DataStore] is injected by DataModule so the repository's merge logic can be unit-tested on the
 * JVM with a temp-file store.
 */
@Singleton
class SettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val profiles: ProfiledPreferences? = null,
) {

    val settings: Flow<LauncherSettings> = dataStore.data.onStart {
        // An older version restores a newer backup by storing the keys it does not know in the type the
        // file gives them (importRaw's fallback): a number as a Long, a text or a truth value as it is.
        // After the upgrade every setting must hold its own type before the first typed read, or that
        // read throws on every launch. A stored value of the right type is left alone; a wrong-typed
        // number is converted (the read clamps it); anything else is dropped so the default applies
        // (SettingsTypes.typed). Where the store is the launcher's view of the settings, it already
        // hands every reader the values so, and this changes nothing; it is what puts a plain store right.
        dataStore.edit { p ->
            val typed = SettingsTypes.typed(p)
            if (typed !== p) {
                p.clear()
                p += typed
            }
        }
    }.map { p ->
        // Clamp the numeric values on read as well as on write: a stale/garbage value left in the
        // store during development (e.g. homeColumns = 0) must never reach the layout math, where a
        // zero column count would spin firstFreeCell() in an infinite loop.
        LauncherSettings(
            dockEnabled = p[Keys.DOCK_ENABLED] ?: true,
            dockColumns = (p[Keys.DOCK_COLUMNS] ?: 4).coerceIn(MIN_COLUMNS, MAX_COLUMNS),
            homeColumns = (p[Keys.HOME_COLUMNS] ?: 4).coerceIn(MIN_COLUMNS, MAX_COLUMNS),
            homeRows = (p[Keys.HOME_ROWS] ?: 6).coerceIn(MIN_ROWS, MAX_ROWS),
            drawerColumns = (p[Keys.DRAWER_COLUMNS] ?: 4).coerceIn(MIN_COLUMNS, MAX_COLUMNS),
            showDrawerSearch = p[Keys.SHOW_DRAWER_SEARCH] ?: true,
            swipeUpForDrawer = p[Keys.SWIPE_UP_DRAWER] ?: true,
            swipeDownForNotifications = p[Keys.SWIPE_DOWN_NOTIF] ?: true,
            folderSwipeOpensFirstApp = p[Keys.FOLDER_SWIPE_FIRST_APP] ?: false,
            hideHomeAppsFromDrawer = p[Keys.HIDE_HOME_APPS_FROM_DRAWER] ?: false,
            showDockLabels = p[Keys.SHOW_DOCK_LABELS] ?: false,
            showHomeLabels = p[Keys.SHOW_HOME_LABELS] ?: true,
            showDrawerLabels = p[Keys.SHOW_DRAWER_LABELS] ?: true,
            showHomeFolderNames = p[Keys.SHOW_HOME_FOLDER_NAMES] ?: true,
            showDrawerFolderNames = p[Keys.SHOW_DRAWER_FOLDER_NAMES] ?: true,
            dockBackgroundOpacity = (p[Keys.DOCK_OPACITY] ?: 0.35f).coerceIn(0f, 1f),
            dockBottomSpacing = (p[Keys.DOCK_BOTTOM_SPACING] ?: 0).coerceIn(0, LauncherSettings.MAX_DOCK_BOTTOM_SPACING),
            dockTopSpace = LauncherSettings.dockSpace((p[Keys.DOCK_TOP_SPACE] ?: LauncherSettings.DEFAULT_DOCK_TOP_SPACE).toLong()),
            dockSideSpace = LauncherSettings.dockSpace((p[Keys.DOCK_SIDE_SPACE] ?: LauncherSettings.DEFAULT_DOCK_SIDE_SPACE).toLong()),
            dockDrawerButton = DockDrawerButton.fromId(p[Keys.DOCK_DRAWER_BUTTON]),
            drawerOpenHaptic = p[Keys.DRAWER_OPEN_HAPTIC] ?: false,
            centerHomeFolders = p[Keys.CENTER_HOME_FOLDERS] ?: false,
            clockShowDate = p[Keys.CLOCK_SHOW_DATE] ?: true,
            clockShowAlarm = p[Keys.CLOCK_SHOW_ALARM] ?: true,
            clockShowEvents = p[Keys.CLOCK_SHOW_EVENTS] ?: true,
            clockDateFormat = ClockDateFormat.fromId(p[Keys.CLOCK_DATE_FORMAT]),
            drawerFolderColor = p[Keys.DRAWER_FOLDER_COLOR],
            drawerFolderOpacity = LauncherSettings.drawerFolderPercent((p[Keys.DRAWER_FOLDER_OPACITY] ?: 100).toLong()),
            drawerFolderLabelColor = p[Keys.DRAWER_FOLDER_LABEL_COLOR],
            folderLabelColor = p[Keys.FOLDER_LABEL_COLOR],
            drawerBackgroundOpacity = (p[Keys.DRAWER_OPACITY] ?: LauncherSettings.DEFAULT_DRAWER_BACKGROUND).coerceIn(0f, 1f),
            showPageIndicator = p[Keys.SHOW_PAGE_INDICATOR] ?: true,
            homePageMarker = (p[Keys.HOME_PAGE_MARKER] ?: LauncherSettings.MARKER_RING)
                .let { if (it == LauncherSettings.MARKER_HOUSE) it else LauncherSettings.MARKER_RING },
            pageSwitchSpeed = (p[Keys.PAGE_SWITCH_SPEED] ?: LauncherSettings.SPEED_NORMAL).let {
                if (it == LauncherSettings.SPEED_FAST || it == LauncherSettings.SPEED_FASTEST) it else LauncherSettings.SPEED_NORMAL
            },
            fontFamily = (p[Keys.FONT_FAMILY] ?: LauncherSettings.FONT_DEFAULT).let {
                if (it in LauncherSettings.FONTS) it else LauncherSettings.FONT_DEFAULT
            },
            baseColour = (p[Keys.BASE_COLOUR] ?: LauncherSettings.BASE_COLOUR_DEFAULT).let {
                if (it in LauncherSettings.BASE_COLOURS) it else LauncherSettings.BASE_COLOUR_DEFAULT
            },
            chameleonLastArgb = p[Keys.CHAMELEON_LAST_ARGB],
            infiniteScroll = p[Keys.INFINITE_SCROLL] ?: true,
            wallpaperScroll = p[Keys.WALLPAPER_SCROLL] ?: true,
            chargingAnimation = p[Keys.CHARGING_ANIMATION] ?: true,
            hidePrivateSpaceWhenLocked = p[Keys.HIDE_PRIVATE_SPACE_LOCKED] ?: false,
            defaultReminderDismissed = p[Keys.DEFAULT_REMINDER_DISMISSED] ?: false,
            showNotificationDots = p[Keys.SHOW_NOTIF_DOTS] ?: true,
            notificationDotCount = p[Keys.NOTIF_DOT_COUNT] ?: true,
            notificationDotScale = (p[Keys.NOTIF_DOT_SCALE] ?: 1.0f).coerceIn(MIN_DOT_SCALE, MAX_DOT_SCALE),
            useThemedIcons = p[Keys.USE_THEMED_ICONS] ?: false,
            iconPackPackage = p[Keys.ICON_PACK] ?: "",
            // A missing id, or one a newer version stored, reads as the system's shape.
            iconShape = IconShape.fromId(p[Keys.ICON_SHAPE]),
            searchContacts = p[Keys.SEARCH_CONTACTS] ?: false,
            searchHiddenApps = p[Keys.SEARCH_HIDDEN_APPS] ?: false,
            leftSwipeAppKey = p[Keys.LEFT_SWIPE_APP_KEY] ?: "",
            weatherAppKey = p[Keys.WEATHER_APP_KEY] ?: "",
            desktopLocked = p[Keys.DESKTOP_LOCKED] ?: false,
            drawerKeyboard = p[Keys.DRAWER_KEYBOARD] ?: false,
            newestApps = p[Keys.NEWEST_APPS] ?: false,
            twoAppRows = p[Keys.TWO_APP_ROWS] ?: false,
            showFrequentApps = p[Keys.SHOW_FREQUENT_APPS] ?: false,
            drawerOpensAtTop = p[Keys.DRAWER_OPENS_AT_TOP] ?: true,
            drawerSearchAtBottom = p[Keys.DRAWER_SEARCH_AT_BOTTOM] ?: false,
            countSystemUsage = p[Keys.COUNT_SYSTEM_USAGE] ?: false,
            sortDrawerFolders = p[Keys.SORT_DRAWER_FOLDERS] ?: false,
            mixDrawerFolders = p[Keys.MIX_DRAWER_FOLDERS] ?: false,
            folderColumns = (p[Keys.FOLDER_COLUMNS] ?: 4).coerceIn(MIN_FOLDER_COLUMNS, MAX_FOLDER_COLUMNS),
            collapsedSettingsSections = parseSections(p[Keys.COLLAPSED_SETTINGS_SECTIONS]),
            drawerBackgroundColor = p[Keys.DRAWER_BACKGROUND_COLOR],
            drawerPictureDim = (p[Keys.DRAWER_PICTURE_DIM] ?: LauncherSettings.DEFAULT_DRAWER_PICTURE_DIM).coerceIn(0f, 1f),
            blurBehindDrawer = p[Keys.BLUR_BEHIND_DRAWER] ?: false,
            drawerBlurStrength =(p[Keys.DRAWER_BLUR_STRENGTH] ?: 1.0f).coerceIn(MIN_DRAWER_BLUR_STRENGTH, MAX_DRAWER_BLUR_STRENGTH),
            themeAllIcons = p[Keys.THEME_ALL_ICONS] ?: false,
            appLabelTextScale = (p[Keys.APP_LABEL_SCALE] ?: 1.0f).coerceIn(MIN_LABEL_SCALE, MAX_LABEL_SCALE),
            iconScale = (p[Keys.ICON_SCALE] ?: 1.0f).coerceIn(MIN_ICON_SCALE, MAX_ICON_SCALE),
            // Unset, the drawer follows home's scale (the one slider before 0.9.8).
            drawerIconScale = (p[Keys.DRAWER_ICON_SCALE] ?: p[Keys.ICON_SCALE] ?: 1.0f).coerceIn(MIN_ICON_SCALE, MAX_ICON_SCALE),
            longPressScale = (p[Keys.LONG_PRESS_SCALE] ?: 1.0f).coerceIn(MIN_LONG_PRESS_SCALE, MAX_LONG_PRESS_SCALE),
            iconSwipeDistance = (p[Keys.ICON_SWIPE_DISTANCE] ?: 1.0f).coerceIn(MIN_ICON_SWIPE_DISTANCE, MAX_ICON_SWIPE_DISTANCE),
            twoLineHomeLabels = p[Keys.TWO_LINE_HOME_LABELS] ?: false,
            twoLineDrawerLabels = p[Keys.TWO_LINE_DRAWER_LABELS] ?: true,
            automaticHomeLabels = p[AUTOMATIC_HOME_LABELS] != null,
            lastHomeWallpaper = WallpaperLook(p[Keys.HOME_WALLPAPER_DARK_TEXT] ?: false, p[Keys.HOME_WALLPAPER_ARGB]),
            appLabelColor = p[Keys.APP_LABEL_COLOR] ?: p[AUTOMATIC_HOME_LABELS] ?: 0xFFFFFFFF.toInt(),
            drawerLabelColor = p[Keys.DRAWER_LABEL_COLOR],
            showStatusBar = p[Keys.SHOW_STATUS_BAR] ?: false,
            showWeather = p[Keys.SHOW_WEATHER] ?: true,
            networkPlaceNames = p[Keys.NETWORK_PLACE_NAMES] ?: false,
            hideSystemStatusBar = p[Keys.HIDE_SYSTEM_STATUS_BAR] ?: false,
            hideSystemNavigationBar = p[Keys.HIDE_SYSTEM_NAVIGATION_BAR] ?: false,
            folderShowLabels = p[Keys.FOLDER_SHOW_LABELS] ?: true,
            folderIconScale = (p[Keys.FOLDER_ICON_SCALE] ?: 1f).coerceIn(MIN_FOLDER_ICON_SCALE, MAX_FOLDER_ICON_SCALE),
            folderSpacing = (p[Keys.FOLDER_SPACING] ?: 1f).coerceIn(MIN_FOLDER_SPACING, MAX_FOLDER_SPACING),
            folderBackgroundColor = p[Keys.FOLDER_BACKGROUND_COLOR],
            folderBackgroundOpacity = (p[Keys.FOLDER_BACKGROUND_OPACITY] ?: 1f).coerceIn(MIN_CARD_OPACITY, 1f),
            smartspaceBackgroundColor = p[Keys.SMARTSPACE_BACKGROUND_COLOR],
            smartspaceBackgroundOpacity =
                (p[Keys.SMARTSPACE_BACKGROUND_OPACITY] ?: LauncherSettings.DEFAULT_SMARTSPACE_BACKGROUND).coerceIn(0f, 1f),
            smartspaceTextScale =
                (p[Keys.SMARTSPACE_TEXT_SCALE] ?: 1f).coerceIn(MIN_SMARTSPACE_TEXT_SCALE, MAX_SMARTSPACE_TEXT_SCALE),
            weatherIconStyle = (p[Keys.WEATHER_ICON_STYLE] ?: LauncherSettings.WEATHER_ICON_EMOJI)
                .let { if (it in LauncherSettings.WEATHER_ICON_STYLES) it else LauncherSettings.WEATHER_ICON_EMOJI },
            // The size by name; a file of an older version has only the flag "large or not".
            weatherIconSize = (p[Keys.WEATHER_ICON_SIZE]
                ?: if (p[Keys.WEATHER_ICON_LARGE] == true) LauncherSettings.WEATHER_SIZE_LARGE else LauncherSettings.WEATHER_SIZE_STANDARD)
                .let { if (it in LauncherSettings.WEATHER_SIZES) it else LauncherSettings.WEATHER_SIZE_STANDARD },
            homeGlassPanel = p[Keys.HOME_GLASS_PANEL] ?: false,
            homeGlassOpacity =
                (p[Keys.HOME_GLASS_OPACITY] ?: LauncherSettings.DEFAULT_GLASS_OPACITY).coerceIn(MIN_GLASS_OPACITY, MAX_GLASS_OPACITY),
            statusBarScrimOpacity = (p[Keys.STATUS_BAR_SCRIM] ?: LauncherSettings.DEFAULT_STATUS_BAR_SCRIM).coerceIn(0f, 1f),
            widgetTonalBackground = p[Keys.WIDGET_TONAL_BACKGROUND] ?: false,
            widgetEdgesAlignWithIcons = p[Keys.WIDGET_INSET_LIKE_ICONS] ?: false,
            notificationWidgetCountStyle = (p[Keys.NOTIF_WIDGET_COUNT_STYLE] ?: LauncherSettings.COUNT_NUMBER)
                .let { if (it == LauncherSettings.COUNT_DOT || it == LauncherSettings.COUNT_NONE) it else LauncherSettings.COUNT_NUMBER },
            doubleTapToLock = p[Keys.DOUBLE_TAP_LOCK] ?: false,
            lockSoundsEnabled = p[Keys.LOCK_SOUNDS_ENABLED] ?: false,
            lockSoundUri = p[Keys.LOCK_SOUND_URI].orEmpty(),
            unlockSoundUri = p[Keys.UNLOCK_SOUND_URI].orEmpty(),
            peoplePrivacy = (p[Keys.PEOPLE_PRIVACY] ?: LauncherSettings.PRIVACY_ALL).let {
                if (it == LauncherSettings.PRIVACY_SENDER || it == LauncherSettings.PRIVACY_COUNT) it
                else LauncherSettings.PRIVACY_ALL
            },
            peopleBatchEnabled = p[Keys.PEOPLE_BATCH_ENABLED] ?: false,
            peopleShowApps = p[Keys.PEOPLE_SHOW_APPS] ?: true,
            homePage = (p[Keys.HOME_PAGE] ?: 0).coerceIn(0, HomeLayoutRepository.MAX_PAGES),
            homePageCount = (p[Keys.HOME_PAGE_COUNT] ?: 0).coerceIn(0, HomeLayoutRepository.MAX_PAGES),
            homeProfileId = ProfiledPreferences.activeId(p),
            peopleBatchTimes = (p[Keys.PEOPLE_BATCH_TIMES] ?: LauncherSettings.DEFAULT_BATCH_TIMES)
                .let { BatchSchedule.parse(it) }
                .let { if (it.isEmpty()) LauncherSettings.DEFAULT_BATCH_TIMES else BatchSchedule.format(it) },
        )
    }

    suspend fun setPeopleBatchEnabled(value: Boolean) = edit { it[Keys.PEOPLE_BATCH_ENABLED] = value }

    /** The home profile that is on, as these settings see it: the one whose own values they show. */
    val homeProfileId: Flow<Long> = dataStore.data.map { ProfiledPreferences.activeId(it) }.distinctUntilChanged()

    /**
     * The home profile that was left because its own values could not be read (another one came on in its
     * place), for as long as the user has not been told ([toldOfLeftHomeProfile]); null when there is none to
     * tell of.
     */
    val leftHomeProfile: Flow<Long?> = profiles?.leftUnread ?: flowOf(null)

    /** The user has been told that the home profile [profileId] was left ([leftHomeProfile]). */
    fun toldOfLeftHomeProfile(profileId: Long) {
        profiles?.toldOfLeftProfile(profileId)
    }

    /** The page HOME returns to and the explicit page count, in one settings snapshot (the page
     *  menu's operations own both; see WorkspacePageOperations). */
    suspend fun setHomePages(home: Int, count: Int) = edit {
        it[Keys.HOME_PAGE] = home.coerceIn(0, HomeLayoutRepository.MAX_PAGES - 1)
        it[Keys.HOME_PAGE_COUNT] = count.coerceIn(0, HomeLayoutRepository.MAX_PAGES)
    }

    suspend fun setPeopleShowApps(value: Boolean) = edit { it[Keys.PEOPLE_SHOW_APPS] = value }

    /** Batch delivery times; normalized through [BatchSchedule], falling back to the default when
     *  nothing parses so the batch can never silently hold messages forever. */
    suspend fun setPeopleBatchTimes(raw: String) = edit { p ->
        val parsed = BatchSchedule.parse(raw)
        p[Keys.PEOPLE_BATCH_TIMES] = if (parsed.isEmpty()) LauncherSettings.DEFAULT_BATCH_TIMES else BatchSchedule.format(parsed)
    }

    // --- People widget: local batch deadlines (also reads legacy Android snoozes) -------------
    // "key\tdeliverAtEpochMs" per line. Device-local: a notification key means nothing elsewhere.

    /** Notification key → local delivery time. Notification text is never persisted. */
    val heldNotifications: Flow<Map<String, Long>> = dataStore.data.map { p ->
        p[Keys.PEOPLE_HELD]?.split("\n")?.filter { it.isNotEmpty() }?.mapNotNull { line ->
            val i = line.indexOf('\t')
            val until = if (i > 0) line.substring(i + 1).toLongOrNull() else null
            if (until == null) null else line.substring(0, i) to until
        }?.toMap() ?: emptyMap()
    }

    suspend fun setHeldNotifications(held: Map<String, Long>) = edit { p ->
        p[Keys.PEOPLE_HELD] = held.entries.joinToString("\n") { (k, v) -> k.replace(SEPARATORS, " ") + "\t" + v }
    }

    // --- People widget aliases ("this notification name is the same person") --------------------
    // One link per line: "aliasKey\ttargetKey" (both PeopleGrouping.personKey values).

    /** alias key → target key. Single-hop: a target is never itself an alias (see [linkPerson]). */
    val peopleAliases: Flow<Map<String, String>> = dataStore.data.map { p -> parseAliases(p[Keys.PEOPLE_ALIASES]) }

    /** Links [alias] to [target]: an existing link on [alias] is replaced, links that pointed at
     *  [alias] follow it to the new target, and a target that is itself an alias resolves first. */
    suspend fun linkPerson(alias: String, target: String, targetName: String, contact: RawContact? = null) = edit { p ->
        val current = parseAliases(p[Keys.PEOPLE_ALIASES])
        val resolved = current[target] ?: target
        if (alias == target || resolved == alias) return@edit
        val next = current
            .mapValues { (_, t) -> if (t == alias) resolved else t }
            .filterKeys { it != alias && it != resolved } + (alias to resolved)
        p[Keys.PEOPLE_ALIASES] = serializeAliases(next.filter { (a, t) -> a != t })

        // Move the pin with the link in this edit, using the pins still stored when it runs.
        val pins = parsePinned(p[Keys.PINNED_PEOPLE])
        val from = pins.find { it.key == alias }
        val to = pins.find { it.key == resolved }
        val lookup = contact?.lookupUri ?: from?.lookupUri.orEmpty()
        if (from == null && (to == null || to.lookupUri.isNotEmpty() || lookup.isEmpty())) return@edit
        // The tile may have been linked again since it was shown. Keep the name the user picked.
        val pin = to ?: PinnedPerson(resolved, targetName)
        val merged = pin.copy(
            lookupUri = pin.lookupUri.ifEmpty { lookup },
            number = pin.number.ifEmpty { contact?.number ?: from?.number.orEmpty() },
            photoUri = pin.photoUri.ifEmpty { contact?.photoUri ?: from?.photoUri.orEmpty() },
        )
        p[Keys.PINNED_PEOPLE] = serializePinned(pins.filterNot { it.key == alias }.withPin(merged))
    }

    /** Removes every link that merges into [target]. */
    suspend fun unlinkPerson(target: String) = edit { p ->
        p[Keys.PEOPLE_ALIASES] = serializeAliases(parseAliases(p[Keys.PEOPLE_ALIASES]).filterValues { it != target })
    }

    private fun parseAliases(raw: String?): Map<String, String> =
        raw?.split("\n")?.filter { it.isNotEmpty() }?.mapNotNull { line ->
            val i = line.indexOf('\t')
            if (i <= 0 || i == line.length - 1) null else line.substring(0, i) to line.substring(i + 1)
        }?.toMap() ?: emptyMap()

    private fun serializeAliases(aliases: Map<String, String>): String =
        aliases.entries.joinToString("\n") { (a, t) -> a.replace(SEPARATORS, " ") + "\t" + t.replace(SEPARATORS, " ") }

    /** What the people widget shows of a notification (see LauncherSettings.PRIVACY_*). */
    suspend fun setPeoplePrivacy(value: String) = edit { it[Keys.PEOPLE_PRIVACY] = value }

    // --- People widget pins ---------------------------------------------------------------------
    // One person per line, tab-separated: "key\tname\tlookupUri\tnumber\tphotoUri". Names are
    // normalized at the write point like folder names, so a plain split round-trips.

    /** People pinned to the people widget, in pin order. */
    val pinnedPeople: Flow<List<PinnedPerson>> = dataStore.data.map { p -> parsePinned(p[Keys.PINNED_PEOPLE]) }

    /** Pins [person] (replacing an earlier pin with the same key, keeping its position). */
    suspend fun pinPerson(person: PinnedPerson) = edit { p ->
        p[Keys.PINNED_PEOPLE] = serializePinned(parsePinned(p[Keys.PINNED_PEOPLE]).withPin(person))
    }

    private fun List<PinnedPerson>.withPin(person: PinnedPerson): List<PinnedPerson> =
        if (any { it.key == person.key }) map { if (it.key == person.key) person else it } else this + person

    suspend fun unpinPerson(key: String) = edit { p ->
        p[Keys.PINNED_PEOPLE] = serializePinned(parsePinned(p[Keys.PINNED_PEOPLE]).filterNot { it.key == key })
    }

    private fun parsePinned(raw: String?): List<PinnedPerson> =
        raw?.split("\n")?.filter { it.isNotEmpty() }?.mapNotNull { line ->
            val parts = line.split('\t')
            val key = parts.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PinnedPerson(
                key = key,
                name = parts.getOrNull(1).orEmpty().ifBlank { key },
                lookupUri = parts.getOrNull(2).orEmpty(),
                number = parts.getOrNull(3).orEmpty(),
                photoUri = parts.getOrNull(4).orEmpty(),
            )
        } ?: emptyList()

    private fun serializePinned(people: List<PinnedPerson>): String =
        people.joinToString("\n") { person ->
            listOf(person.key, person.name, person.lookupUri, person.number, person.photoUri)
                .joinToString("\t") { it.replace(SEPARATORS, " ") }
        }

    suspend fun setDoubleTapToLock(value: Boolean) = edit { it[Keys.DOUBLE_TAP_LOCK] = value }
    suspend fun setLockSoundsEnabled(value: Boolean) = edit { it[Keys.LOCK_SOUNDS_ENABLED] = value }
    suspend fun setLockSoundUri(uri: String) = edit { it[Keys.LOCK_SOUND_URI] = uri }
    suspend fun setUnlockSoundUri(uri: String) = edit { it[Keys.UNLOCK_SOUND_URI] = uri }

    /** App keys hidden from the app drawer (see AppItem.key). */
    val hiddenApps: Flow<Set<String>> = dataStore.data.map { p ->
        p[Keys.HIDDEN_APPS]?.split("\n")?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    }

    suspend fun setAppHidden(key: String, hidden: Boolean) = edit { p ->
        val current = (p[Keys.HIDDEN_APPS]?.split("\n")?.filter { it.isNotEmpty() } ?: emptyList()).toMutableSet()
        if (hidden) current.add(key) else current.remove(key)
        p[Keys.HIDDEN_APPS] = current.joinToString("\n")
    }

    /** User-chosen custom app labels (AppItem.key -> label), applied over the system label. */
    val customLabels: Flow<Map<String, String>> = dataStore.data.map { p -> parseLabels(p[Keys.CUSTOM_LABELS]) }

    /** Sets (or, for a blank [label], clears) the custom label for [key]. */
    suspend fun setCustomLabel(key: String, label: String?) = edit { it.putAppLabel(key, label) }

    private fun MutablePreferences.putAppLabel(key: String, label: String?) {
        val current = parseLabels(this[Keys.CUSTOM_LABELS]).toMutableMap()
        val trimmed = label?.trim().orEmpty()
        if (trimmed.isEmpty()) current.remove(key) else current[key] = trimmed
        this[Keys.CUSTOM_LABELS] = current.entries.joinToString("\n") { "${it.key}\t${it.value}" }
    }

    /** "Swipe up opens": the app a swipe up on an app's icon opens, on home and in the dock
     *  (AppItem.key of the icon -> AppItem.key of the app). An icon without an entry keeps the usual swipe. */
    val swipeUpApps: Flow<Map<String, String>> = dataStore.data.map { p -> parseLabels(p[Keys.SWIPE_UP_APPS]) }

    /** Sets (or, for null, clears) the app a swipe up on the icon of [key] opens. */
    suspend fun setSwipeUpApp(key: String, target: String?) = edit { p ->
        val current = parseLabels(p[Keys.SWIPE_UP_APPS]).toMutableMap()
        if (target == null) current.remove(key) else current[key] = target
        p[Keys.SWIPE_UP_APPS] = current.entries.joinToString("\n") { "${it.key}\t${it.value}" }
    }

    /** "Swipe down opens": the same pairing for a swipe DOWN on the icon, kept apart from [swipeUpApps]. */
    val swipeDownApps: Flow<Map<String, String>> = dataStore.data.map { p -> parseLabels(p[Keys.SWIPE_DOWN_APPS]) }

    /** Sets (or, for null, clears) the app a swipe down on the icon of [key] opens. */
    suspend fun setSwipeDownApp(key: String, target: String?) = edit { p ->
        val current = parseLabels(p[Keys.SWIPE_DOWN_APPS]).toMutableMap()
        if (target == null) current.remove(key) else current[key] = target
        p[Keys.SWIPE_DOWN_APPS] = current.entries.joinToString("\n") { "${it.key}\t${it.value}" }
    }

    /** Icons the user picked for single apps (AppItem.key -> icon), shown in place of their own. */
    val customIcons: Flow<Map<String, CustomIcon>> = dataStore.data.map { p -> parseIcons(p[Keys.CUSTOM_ICONS]) }

    /** Sets (or, for null, clears) the icon picked for the app [key]. */
    suspend fun setCustomIcon(key: String, icon: CustomIcon?) {
        setAppAppearance(key, null, icon)
    }

    /** Save both parts of an app edit together. A null label keeps the old name, a blank one clears it.
     *  The icon replaced by this write can then be checked for an unused image file. */
    internal suspend fun setAppAppearance(key: String, label: String?, icon: CustomIcon?): CustomIcon? {
        var previous: CustomIcon? = null
        edit { p ->
            if (label != null) p.putAppLabel(key, label)
            val icons = parseIcons(p[Keys.CUSTOM_ICONS]).toMutableMap()
            previous = if (icon == null) icons.remove(key) else icons.put(key, icon)
            p[Keys.CUSTOM_ICONS] = serializeIcons(icons)
        }
        return previous
    }

    /** Icons the user picked for folders ([FolderIconKey] -> icon), shown in place of the preview. */
    val folderIcons: Flow<Map<String, CustomIcon>> = dataStore.data.map { p -> parseIcons(p[Keys.FOLDER_ICONS]) }

    /** [folderIcons] with the home profile they are of, both read from the same stored state: a folder's key
     *  says nothing outside its profile, so whoever shows the icons beside a layout must know whose they are. */
    val folderIconsOfProfile: Flow<HomeFolderIcons> = dataStore.data
        .map { p ->
            HomeFolderIcons(ProfiledPreferences.activeId(p), parseIcons(p[Keys.FOLDER_ICONS]), parseFolders(p[Keys.DRAWER_FOLDERS]))
        }
        .distinctUntilChanged()

    /** Sets (or, for null, clears) the icon picked for the folder [key] (see [FolderIconKey]). */
    suspend fun setFolderIcon(key: String, icon: CustomIcon?) = edit { p ->
        p[Keys.FOLDER_ICONS] = serializeIcons(parseIcons(p[Keys.FOLDER_ICONS]).toMutableMap().apply {
            if (icon == null) remove(key) else put(key, icon)
        })
    }

    /** The folders' own icons in EVERY home profile (a folder's key says nothing outside its profile, so
     *  only the icons): what still uses a saved picture, whichever profile is on. */
    suspend fun folderIconsOfEveryProfile(): List<CustomIcon> =
        if (profiles == null) folderIcons.first().values.toList()
        else ownValuesOfEveryProfile().flatMap { parseIcons(it[Keys.FOLDER_ICONS]).values }

    /**
     * After the layout of the home profile [profileId] was copied from another: its home folders' own icons,
     * filed by the row ids of the folders they were copied from, move to the new rows' ids ([newIds], old to
     * new). An icon of a home folder that is not in [newIds] has no folder here and goes; the drawer's
     * folders keep their ids and their icons.
     */
    suspend fun moveHomeFolderIcons(profileId: Long, newIds: Map<Long, Long>) {
        val newKeys = newIds.entries.associate { (old, new) -> FolderIconKey.home(old) to FolderIconKey.home(new) }
        val move: (MutablePreferences) -> Unit = { p ->
            val icons = parseIcons(p[Keys.FOLDER_ICONS])
            if (icons.isNotEmpty()) {
                val moved = LinkedHashMap<String, CustomIcon>()
                for ((key, icon) in icons) {
                    val target = if (FolderIconKey.isDrawer(key)) key else newKeys[key] ?: continue
                    moved[target] = icon
                }
                if (moved.isEmpty()) p.remove(Keys.FOLDER_ICONS) else p[Keys.FOLDER_ICONS] = serializeIcons(moved)
            }
        }
        // By its id, whichever profile is on: "the one that is on" can be another one a moment later.
        if (profiles == null) edit(move) else profiles.updateProfile(profileId, move)
    }

    /**
     * The own values of EVERY home profile, by the list of profiles and under the lock that changes it
     * ([ProfiledPreferences.valuesOfEveryProfile]). Not "the one that is on, then the others": the profile that
     * is on can change between two readings, and then one profile was read twice and another not at all. And
     * not one profile at a time: a profile's values can move while the list is gone through (its folder
     * pictures were deleted as unused either way). Empty where this repository was given a plain store.
     */
    private suspend fun ownValuesOfEveryProfile(): List<Preferences> = profiles?.valuesOfEveryProfile().orEmpty()

    /** Icons the user picked for pinned shortcuts ([ShortcutIconKey] -> icon), shown in place of the
     *  icon the app pinned them with (issue #23: a browser's web shortcuts dressed from an icon pack). */
    val shortcutIcons: Flow<Map<String, CustomIcon>> = dataStore.data.map { p -> parseIcons(p[Keys.SHORTCUT_ICONS]) }

    val shortcutLabels: Flow<Map<String, String>> = dataStore.data.map { parseLabels(it[Keys.SHORTCUT_LABELS]) }

    /** Read both choices from one snapshot so a save cannot show a new icon with the old name. */
    val shortcutChoices = dataStore.data.map {
        parseIcons(it[Keys.SHORTCUT_ICONS]) to parseLabels(it[Keys.SHORTCUT_LABELS])
    }.distinctUntilChanged()

    suspend fun setShortcutIcon(key: String, icon: CustomIcon?) = editShortcut(key, icon, null, false)

    /** Null from the editor leaves an unchanged name alone. Reset and final removal clear both. */
    suspend fun editShortcut(key: String, icon: CustomIcon?, label: String?, changeLabel: Boolean) = edit { p ->
        if (key.any { it == '\t' || it == '\n' || it == '\r' }) return@edit
        p[Keys.SHORTCUT_ICONS] = serializeIcons(parseIcons(p[Keys.SHORTCUT_ICONS]).toMutableMap().apply {
            if (icon == null) remove(key) else put(key, icon)
        })
        if (changeLabel) {
            val labels = parseLabels(p[Keys.SHORTCUT_LABELS]).toMutableMap()
            val name = label.orEmpty().trim().replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
            if (name.isEmpty()) labels.remove(key) else labels[key] = name
            p[Keys.SHORTCUT_LABELS] = labels.entries.joinToString("\n") { "${it.key}\t${it.value}" }
        }
    }

    private fun parseLabels(raw: String?): Map<String, String> =
        raw?.split("\n")?.filter { it.isNotEmpty() }?.mapNotNull { line ->
            val i = line.indexOf('\t')
            if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
        }?.toMap() ?: emptyMap()

    // --- App-drawer folders ----------------------------------------------------------------------
    // Serialized one folder per line, tab-separated fields: "id\tname\tkey1\tkey2...". App keys
    // never contain a tab; folder names are normalized in serializeFolders, so a plain split
    // round-trips cleanly.

    val drawerFolders: Flow<List<DrawerFolder>> = dataStore.data.map { p -> parseFolders(p[Keys.DRAWER_FOLDERS]) }

    /** Creates an empty drawer folder, returns its new id. A deleted folder's id comes back this way,
     *  so an icon still filed under it is dropped: a new folder starts with its preview. */
    suspend fun createDrawerFolder(name: String): Long {
        var newId = 1L
        edit { p ->
            val folders = parseFolders(p[Keys.DRAWER_FOLDERS])
            newId = (folders.maxOfOrNull { it.id } ?: 0L) + 1L
            p[Keys.DRAWER_FOLDERS] = serializeFolders(folders + DrawerFolder(newId, name, emptyList()))
            dropFolderIcon(p, FolderIconKey.drawer(newId))
        }
        return newId
    }

    suspend fun renameDrawerFolder(id: Long, name: String) = editFolders { folders ->
        folders.map { if (it.id == id) it.copy(name = name) else it }
    }

    /** Deletes a drawer folder and its icon (an image file stays: see CustomIconStore.deleteDrawerFolder). */
    suspend fun deleteDrawerFolder(id: Long) = edit { p ->
        p[Keys.DRAWER_FOLDERS] = serializeFolders(parseFolders(p[Keys.DRAWER_FOLDERS]).filterNot { it.id == id })
        dropFolderIcon(p, FolderIconKey.drawer(id))
    }

    private fun dropFolderIcon(p: MutablePreferences, key: String) {
        val icons = parseIcons(p[Keys.FOLDER_ICONS])
        if (key in icons) p[Keys.FOLDER_ICONS] = serializeIcons(icons - key)
    }

    suspend fun addAppsToDrawerFolder(id: Long, keys: List<String>) = editFolders { folders ->
        folders.map { f ->
            if (f.id == id) f.copy(appKeys = (f.appKeys + keys).distinct()) else f
        }
    }

    suspend fun removeAppFromDrawerFolder(id: Long, key: String) = editFolders { folders ->
        folders.map { f -> if (f.id == id) f.copy(appKeys = f.appKeys - key) else f }
    }

    /**
     * Puts the apps of the drawer folder [id] in the order of [keysInOrder] (app keys): the editor's "Sort
     * A-Z" (issue #32), as a home folder's ([HomeLayoutRepository.sortFolder]). An app the list does not name
     * (one that is not installed right now, and so has no name to sort by) keeps its place after the named
     * ones. Done once: an app added later goes to the end again.
     */
    suspend fun sortDrawerFolder(id: Long, keysInOrder: List<String>) = editFolders { folders ->
        val rank = keysInOrder.withIndex().associate { (index, key) -> key to index }
        // sortedBy is stable: the unnamed apps stay in the order they had.
        folders.map { f -> if (f.id == id) f.copy(appKeys = f.appKeys.sortedBy { rank[it] ?: Int.MAX_VALUE }) else f }
    }

    /** Moves a drawer folder [by] places among the folders (negative = earlier), stopping at the ends. */
    suspend fun moveDrawerFolder(id: Long, by: Int) = editFolders { folders ->
        val from = folders.indexOfFirst { it.id == id }
        if (from < 0) return@editFolders folders
        val to = (from + by).coerceIn(0, folders.lastIndex)
        if (to == from) folders else folders.toMutableList().apply { add(to, removeAt(from)) }
    }

    private suspend fun editFolders(block: (List<DrawerFolder>) -> List<DrawerFolder>) = edit { p ->
        p[Keys.DRAWER_FOLDERS] = serializeFolders(block(parseFolders(p[Keys.DRAWER_FOLDERS])))
    }

    private fun parseFolders(raw: String?): List<DrawerFolder> =
        raw?.split("\n")?.filter { it.isNotEmpty() }?.mapNotNull { line ->
            val parts = line.split('\t')
            val id = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            DrawerFolder(id, parts.getOrNull(1).orEmpty(), parts.drop(2).filter { it.isNotEmpty() })
        } ?: emptyList()

    private fun serializeFolders(folders: List<DrawerFolder>): String =
        folders.joinToString("\n") { f ->
            // The record format is tab/newline-separated; a pasted separator in a folder name would
            // truncate the record and corrupt the member list — normalize at the one write point.
            val safeName = f.name.replace(SEPARATORS, " ")
            (listOf(f.id.toString(), safeName) + f.appKeys).joinToString("\t")
        }

    private val SEPARATORS = Regex("[\\t\\n\\r]+")

    suspend fun setDockEnabled(value: Boolean) = edit { it[Keys.DOCK_ENABLED] = value }
    suspend fun setDockColumns(value: Int) = edit { it[Keys.DOCK_COLUMNS] = value.coerceIn(MIN_COLUMNS, MAX_COLUMNS) }

    /**
     * The grid of the home profile [profileId], whichever profile is on; null when there is no such profile.
     * For what is about one profile by name and not about the one that is on: the first start's default
     * layout is the first profile's, and another profile can be on by then. Clamped as [settings] clamps it.
     */
    suspend fun gridOfHomeProfile(profileId: Long): HomeProfileGrid? {
        val seen = dataStore.data.first()
        if (ProfiledPreferences.listed(seen).none { it.id == profileId }) return null
        val own = if (profiles == null || ProfiledPreferences.activeId(seen) == profileId) seen else profiles.profileValues(profileId)
        return HomeProfileGrid(
            homeColumns = (own[Keys.HOME_COLUMNS] ?: 4).coerceIn(MIN_COLUMNS, MAX_COLUMNS),
            homeRows = (own[Keys.HOME_ROWS] ?: 6).coerceIn(MIN_ROWS, MAX_ROWS),
            dockColumns = (own[Keys.DOCK_COLUMNS] ?: 4).coerceIn(MIN_COLUMNS, MAX_COLUMNS),
        )
    }

    /**
     * Whether there is a home profile [profileId], as that changes. For what waits for something on one
     * profile's behalf (the first start waits for the app list to seed the first profile's dock) and must
     * stop waiting when the profile is deleted meanwhile.
     */
    fun homeProfileListed(profileId: Long): Flow<Boolean> =
        dataStore.data.map { seen -> ProfiledPreferences.listed(seen).any { it.id == profileId } }.distinctUntilChanged()

    /** The dock's columns of the home profile [profileId], whichever profile is on; nothing for a profile
     *  that is not there ([gridOfHomeProfile]). */
    suspend fun setDockColumnsOf(profileId: Long, value: Int) {
        val columns = value.coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        if (profiles == null) {
            if (ProfiledPreferences.listed(dataStore.data.first()).any { it.id == profileId }) edit { it[Keys.DOCK_COLUMNS] = columns }
        } else {
            profiles.updateListedProfile(profileId) { it[Keys.DOCK_COLUMNS] = columns }
        }
    }
    suspend fun setHomeColumns(value: Int) = edit { it[Keys.HOME_COLUMNS] = value.coerceIn(MIN_COLUMNS, MAX_COLUMNS) }
    suspend fun setHomeRows(value: Int) = edit { it[Keys.HOME_ROWS] = value.coerceIn(MIN_ROWS, MAX_ROWS) }
    suspend fun setDrawerColumns(value: Int) = edit { it[Keys.DRAWER_COLUMNS] = value.coerceIn(MIN_COLUMNS, MAX_COLUMNS) }
    suspend fun setShowDrawerSearch(value: Boolean) = edit { it[Keys.SHOW_DRAWER_SEARCH] = value }
    suspend fun setSwipeUpForDrawer(value: Boolean) = edit { it[Keys.SWIPE_UP_DRAWER] = value }
    suspend fun setSwipeDownForNotifications(value: Boolean) = edit { it[Keys.SWIPE_DOWN_NOTIF] = value }
    suspend fun setFolderSwipeOpensFirstApp(value: Boolean) = edit { it[Keys.FOLDER_SWIPE_FIRST_APP] = value }
    suspend fun setHideHomeAppsFromDrawer(value: Boolean) = edit { it[Keys.HIDE_HOME_APPS_FROM_DRAWER] = value }
    suspend fun setWidgetEdgesAlignWithIcons(value: Boolean) = edit { it[Keys.WIDGET_INSET_LIKE_ICONS] = value }
    suspend fun setShowDockLabels(value: Boolean) = edit { it[Keys.SHOW_DOCK_LABELS] = value }
    suspend fun setShowHomeLabels(value: Boolean) = edit { it[Keys.SHOW_HOME_LABELS] = value }
    suspend fun setShowDrawerLabels(value: Boolean) = edit { it[Keys.SHOW_DRAWER_LABELS] = value }
    suspend fun setShowHomeFolderNames(value: Boolean) = edit { it[Keys.SHOW_HOME_FOLDER_NAMES] = value }
    suspend fun setShowDrawerFolderNames(value: Boolean) = edit { it[Keys.SHOW_DRAWER_FOLDER_NAMES] = value }
    suspend fun setDockBackgroundOpacity(value: Float) = edit { it[Keys.DOCK_OPACITY] = value.coerceIn(0f, 1f) }
    /** Room under the dock in dp (issue #24), clamped to 0..[LauncherSettings.MAX_DOCK_BOTTOM_SPACING]. */
    suspend fun setDockBottomSpacing(value: Int) =
        edit { it[Keys.DOCK_BOTTOM_SPACING] = value.coerceIn(0, LauncherSettings.MAX_DOCK_BOTTOM_SPACING) }
    suspend fun setDockTopSpace(value: Int) = edit { it[Keys.DOCK_TOP_SPACE] = LauncherSettings.dockSpace(value.toLong()) }
    suspend fun setDockSideSpace(value: Int) = edit { it[Keys.DOCK_SIDE_SPACE] = LauncherSettings.dockSpace(value.toLong()) }
    suspend fun setDockDrawerButton(value: DockDrawerButton) = edit { it[Keys.DOCK_DRAWER_BUTTON] = value.id }
    suspend fun setDrawerOpenHaptic(value: Boolean) = edit { it[Keys.DRAWER_OPEN_HAPTIC] = value }
    suspend fun setCenterHomeFolders(value: Boolean) = edit { it[Keys.CENTER_HOME_FOLDERS] = value }
    suspend fun setClockShowDate(value: Boolean) = edit { it[Keys.CLOCK_SHOW_DATE] = value }
    suspend fun setClockShowAlarm(value: Boolean) = edit { it[Keys.CLOCK_SHOW_ALARM] = value }
    suspend fun setClockShowEvents(value: Boolean) = edit { it[Keys.CLOCK_SHOW_EVENTS] = value }
    suspend fun setClockDateFormat(value: ClockDateFormat) = edit { it[Keys.CLOCK_DATE_FORMAT] = value.id }

    suspend fun setDrawerFolderColor(value: Int?) = edit {
        if (value == null) it.remove(Keys.DRAWER_FOLDER_COLOR) else it[Keys.DRAWER_FOLDER_COLOR] = value
    }

    suspend fun setDrawerFolderOpacity(value: Int) = edit {
        it[Keys.DRAWER_FOLDER_OPACITY] = LauncherSettings.drawerFolderPercent(value.toLong())
    }

    suspend fun setDrawerFolderLabelColor(value: Int?) = edit {
        if (value == null) it.remove(Keys.DRAWER_FOLDER_LABEL_COLOR) else it[Keys.DRAWER_FOLDER_LABEL_COLOR] = value
    }

    suspend fun setFolderLabelColor(value: Int?) = edit {
        if (value == null) it.remove(Keys.FOLDER_LABEL_COLOR) else it[Keys.FOLDER_LABEL_COLOR] = value
    }
    suspend fun setDrawerBackgroundOpacity(value: Float) = edit { it[Keys.DRAWER_OPACITY] = value.coerceIn(0f, 1f) }
    suspend fun setShowPageIndicator(value: Boolean) = edit { it[Keys.SHOW_PAGE_INDICATOR] = value }
    /** Home-page marker style of the page dots (see LauncherSettings.MARKER_*). */
    suspend fun setHomePageMarker(style: String) = edit { it[Keys.HOME_PAGE_MARKER] = style }

    /** How fast the home pager settles on a page ([LauncherSettings.SPEED_NORMAL] / FAST / FASTEST). */
    suspend fun setPageSwitchSpeed(speed: String) = edit { it[Keys.PAGE_SWITCH_SPEED] = speed }

    /** The launcher's font, one of [LauncherSettings.FONTS]; anything else reads back as the default. */
    suspend fun setFontFamily(font: String) = edit { it[Keys.FONT_FAMILY] = font }

    /** The base colour, one of [LauncherSettings.BASE_COLOURS]; anything else reads back as the default. */
    suspend fun setBaseColour(colour: String) = edit { it[Keys.BASE_COLOUR] = colour }

    /** The wallpaper colour the Chameleon follows right now, remembered for the next start's first frame. */
    suspend fun setChameleonLastArgb(argb: Int?) = edit {
        if (argb == null) it.remove(Keys.CHAMELEON_LAST_ARGB) else it[Keys.CHAMELEON_LAST_ARGB] = argb
    }
    suspend fun setInfiniteScroll(value: Boolean) = edit { it[Keys.INFINITE_SCROLL] = value }

    /** Whether the system wallpaper moves with the home pages. */
    suspend fun setWallpaperScroll(value: Boolean) = edit { it[Keys.WALLPAPER_SCROLL] = value }
    suspend fun setChargingAnimation(value: Boolean) = edit { it[Keys.CHARGING_ANIMATION] = value }

    /** Whether the private space's entry stays out of sight while the space is locked (Android 15). */
    suspend fun setHidePrivateSpaceWhenLocked(value: Boolean) = edit { it[Keys.HIDE_PRIVATE_SPACE_LOCKED] = value }
    suspend fun setShowNotificationDots(value: Boolean) = edit { it[Keys.SHOW_NOTIF_DOTS] = value }
    suspend fun setNotificationDotCount(value: Boolean) = edit { it[Keys.NOTIF_DOT_COUNT] = value }
    suspend fun setNotificationDotScale(value: Float) =
        edit { it[Keys.NOTIF_DOT_SCALE] = value.coerceIn(MIN_DOT_SCALE, MAX_DOT_SCALE) }
    suspend fun setUseThemedIcons(value: Boolean) = edit { it[Keys.USE_THEMED_ICONS] = value }

    /** Sets (or clears, for blank) the selected third-party icon pack package. */
    suspend fun setIconPackPackage(pkg: String) = edit { it[Keys.ICON_PACK] = pkg.trim() }
    suspend fun setIconShape(shape: IconShape) = edit { it[Keys.ICON_SHAPE] = shape.id }

    /** Count indicator style of the built-in notifications widget (see LauncherSettings.COUNT_*). */
    suspend fun setWidgetTonalBackground(value: Boolean) = edit { it[Keys.WIDGET_TONAL_BACKGROUND] = value }
    suspend fun setNotificationWidgetCountStyle(style: String) = edit { it[Keys.NOTIF_WIDGET_COUNT_STYLE] = style }
    suspend fun setSearchContacts(value: Boolean) = edit { it[Keys.SEARCH_CONTACTS] = value }

    /** Sets (or, for a blank/null [key], clears) the app launched by the left-edge home swipe. */
    suspend fun setLeftSwipeAppKey(key: String?) = edit { it[Keys.LEFT_SWIPE_APP_KEY] = key?.trim().orEmpty() }

    /** Sets (or, for a blank/null [key], clears) the app a tap on the weather line opens. */
    suspend fun setWeatherAppKey(key: String?) = edit { it[Keys.WEATHER_APP_KEY] = key?.trim().orEmpty() }

    /** Locks/unlocks the desktop layout (blocks moving/removing/adding home + dock items). */
    suspend fun setDesktopLocked(value: Boolean) = edit { it[Keys.DESKTOP_LOCKED] = value }

    /** Whether the app-drawer search also finds hidden apps (discussion #34). */
    suspend fun setSearchHiddenApps(value: Boolean) = edit { it[Keys.SEARCH_HIDDEN_APPS] = value }

    /** Toggles the "most used" row in the app drawer. */
    suspend fun setDrawerKeyboard(value: Boolean) = edit { it[Keys.DRAWER_KEYBOARD] = value }
    suspend fun setAppsCard(enabled: Boolean, newest: Boolean) = edit {
        it[Keys.SHOW_FREQUENT_APPS] = enabled
        it[Keys.NEWEST_APPS] = enabled && newest
    }
    suspend fun setTwoAppRows(value: Boolean) = edit { it[Keys.TWO_APP_ROWS] = value }
    suspend fun setShowFrequentApps(value: Boolean) = edit { it[Keys.SHOW_FREQUENT_APPS] = value }

    /** Whether the app drawer reopens at the top vs. remembers its last scroll position. */
    suspend fun setDrawerOpensAtTop(value: Boolean) = edit { it[Keys.DRAWER_OPENS_AT_TOP] = value }
    suspend fun setDrawerSearchAtBottom(value: Boolean) = edit { it[Keys.DRAWER_SEARCH_AT_BOTTOM] = value }
    /** "Count apps opened elsewhere". Turned on, the count starts at [now]; turned off, its bookkeeping goes
     *  ([AppUsageRepository.countingSwitched]). */
    suspend fun setCountSystemUsage(value: Boolean, now: Long = System.currentTimeMillis()) = edit {
        val was = it[Keys.COUNT_SYSTEM_USAGE] ?: false
        it[Keys.COUNT_SYSTEM_USAGE] = value
        AppUsageRepository.countingSwitched(it, was = was, on = value, now = now)
    }
    suspend fun setSortDrawerFolders(value: Boolean) = edit { it[Keys.SORT_DRAWER_FOLDERS] = value }
    suspend fun setMixDrawerFolders(value: Boolean) = edit { it[Keys.MIX_DRAWER_FOLDERS] = value }
    suspend fun setBlurBehindDrawer(value: Boolean) = edit { it[Keys.BLUR_BEHIND_DRAWER] = value }

    /** Multiplier on the drawer blur's radius (clamped to the slider's range). */
    suspend fun setDrawerBlurStrength(value: Float) =
        edit { it[Keys.DRAWER_BLUR_STRENGTH] = value.coerceIn(MIN_DRAWER_BLUR_STRENGTH, MAX_DRAWER_BLUR_STRENGTH) }

    /** ARGB colour of the app drawer's background, or [LauncherSettings.DRAWER_COLOR_TRANSPARENT] for none; null
     *  brings the theme's own surface back. */
    suspend fun setDrawerBackgroundColor(argb: Int?) = edit {
        if (argb == null) it.remove(Keys.DRAWER_BACKGROUND_COLOR) else it[Keys.DRAWER_BACKGROUND_COLOR] = argb
    }

    /** How much the user's own picture behind the drawer is darkened, 0 (not at all) to 1 (black). */
    suspend fun setDrawerPictureDim(value: Float) = edit { it[Keys.DRAWER_PICTURE_DIM] = value.coerceIn(0f, 1f) }

    suspend fun setThemeAllIcons(value: Boolean) = edit { it[Keys.THEME_ALL_ICONS] = value }
    suspend fun setFolderColumns(value: Int) =
        edit { it[Keys.FOLDER_COLUMNS] = value.coerceIn(MIN_FOLDER_COLUMNS, MAX_FOLDER_COLUMNS) }

    /** Folds or opens the settings section [id]; the folded ids live in one comma-separated string. */
    suspend fun setSettingsSectionCollapsed(id: String, collapsed: Boolean) = edit { p ->
        val current = parseSections(p[Keys.COLLAPSED_SETTINGS_SECTIONS])
        val next = if (collapsed) current + id else current - id
        p[Keys.COLLAPSED_SETTINGS_SECTIONS] = next.joinToString(",")
    }

    private fun parseSections(raw: String?): Set<String> =
        raw.orEmpty().split(',').map { it.trim() }.filterTo(LinkedHashSet()) { it.isNotEmpty() }

    /** Size multiplier for app icon labels (clamped to the slider's range). */
    suspend fun setAppLabelTextScale(value: Float) =
        edit { it[Keys.APP_LABEL_SCALE] = value.coerceIn(MIN_LABEL_SCALE, MAX_LABEL_SCALE) }

    /** Size multiplier for app icons on home, the dock and home folders (clamped to the slider's range). */
    suspend fun setIconScale(value: Float) =
        edit { it[Keys.ICON_SCALE] = value.coerceIn(MIN_ICON_SCALE, MAX_ICON_SCALE) }

    /** Size multiplier for the app drawer's icons (clamped to the slider's range); once set, the drawer
     *  no longer follows [setIconScale]. */
    suspend fun setDrawerIconScale(value: Float) =
        edit { it[Keys.DRAWER_ICON_SCALE] = value.coerceIn(MIN_ICON_SCALE, MAX_ICON_SCALE) }

    /** Multiplier on the system long-press timeout (clamped to the slider's range). */
    suspend fun setLongPressScale(value: Float) =
        edit { it[Keys.LONG_PRESS_SCALE] = value.coerceIn(MIN_LONG_PRESS_SCALE, MAX_LONG_PRESS_SCALE) }

    /** Multiplier on the travel of a swipe from an icon with its own swipe action (clamped to the slider's range). */
    suspend fun setIconSwipeDistance(value: Float) =
        edit { it[Keys.ICON_SWIPE_DISTANCE] = value.coerceIn(MIN_ICON_SWIPE_DISTANCE, MAX_ICON_SWIPE_DISTANCE) }

    /** Keep the system wallpaper report for the first home frame of the next start. */
    suspend fun setLastHomeWallpaper(look: WallpaperLook) = edit {
        it[Keys.HOME_WALLPAPER_DARK_TEXT] = look.supportsDarkText
        val color = look.color
        if (color == null) it.remove(Keys.HOME_WALLPAPER_ARGB) else it[Keys.HOME_WALLPAPER_ARGB] = color
    }

    /** Home label ARGB, or null to follow the wallpaper and remember the fixed swatch. */
    suspend fun setAppLabelColor(argb: Int?) = edit {
        if (argb == null) {
            it[AUTOMATIC_HOME_LABELS] = it[Keys.APP_LABEL_COLOR] ?: it[AUTOMATIC_HOME_LABELS] ?: -1
        } else {
            it[Keys.APP_LABEL_COLOR] = argb
            it.remove(AUTOMATIC_HOME_LABELS)
        }
    }
    /** ARGB colour of the app drawer's grid labels; null clears back to the automatic black or white. */
    suspend fun setDrawerLabelColor(argb: Int?) = edit {
        if (argb == null) it.remove(Keys.DRAWER_LABEL_COLOR) else it[Keys.DRAWER_LABEL_COLOR] = argb
    }

    /** Lets home-screen labels wrap onto a second line (apps, folders, shortcuts; not the dock). */
    suspend fun setTwoLineHomeLabels(value: Boolean) = edit { it[Keys.TWO_LINE_HOME_LABELS] = value }

    /** Lets app-drawer labels wrap onto a second line. */
    suspend fun setTwoLineDrawerLabels(value: Boolean) = edit { it[Keys.TWO_LINE_DRAWER_LABELS] = value }

    /** Shows/hides the home status bar (clock + battery + signal). */
    suspend fun setShowStatusBar(value: Boolean) = edit { it[Keys.SHOW_STATUS_BAR] = value }

    suspend fun setShowWeather(value: Boolean) = edit { it[Keys.SHOW_WEATHER] = value }

    suspend fun setNetworkPlaceNames(value: Boolean) = edit { it[Keys.NETWORK_PLACE_NAMES] = value }

    /** Hides/shows the system status bar while the launcher is foreground (immersive home). */
    suspend fun setHideSystemStatusBar(value: Boolean) = edit { it[Keys.HIDE_SYSTEM_STATUS_BAR] = value }
    suspend fun setHideSystemNavigationBar(value: Boolean) = edit { it[Keys.HIDE_SYSTEM_NAVIGATION_BAR] = value }

    // The open folder's look (Settings > Folders).
    suspend fun setFolderShowLabels(value: Boolean) = edit { it[Keys.FOLDER_SHOW_LABELS] = value }
    suspend fun setFolderIconScale(value: Float) =
        edit { it[Keys.FOLDER_ICON_SCALE] = value.coerceIn(MIN_FOLDER_ICON_SCALE, MAX_FOLDER_ICON_SCALE) }
    suspend fun setFolderSpacing(value: Float) =
        edit { it[Keys.FOLDER_SPACING] = value.coerceIn(MIN_FOLDER_SPACING, MAX_FOLDER_SPACING) }
    /** ARGB colour of the open folder's card; null brings the theme's own surface back. */
    suspend fun setFolderBackgroundColor(argb: Int?) = edit {
        if (argb == null) it.remove(Keys.FOLDER_BACKGROUND_COLOR) else it[Keys.FOLDER_BACKGROUND_COLOR] = argb
    }
    suspend fun setFolderBackgroundOpacity(value: Float) =
        edit { it[Keys.FOLDER_BACKGROUND_OPACITY] = value.coerceIn(MIN_CARD_OPACITY, 1f) }

    // The clock/weather widget's look (Settings > Clock and weather widget).
    /** ARGB colour of the widget's card; null brings its own (the dark veil or the theme's surface) back. */
    suspend fun setSmartspaceBackgroundColor(argb: Int?) = edit {
        if (argb == null) it.remove(Keys.SMARTSPACE_BACKGROUND_COLOR) else it[Keys.SMARTSPACE_BACKGROUND_COLOR] = argb
    }
    suspend fun setSmartspaceBackgroundOpacity(value: Float) =
        edit { it[Keys.SMARTSPACE_BACKGROUND_OPACITY] = value.coerceIn(0f, 1f) }
    suspend fun setSmartspaceTextScale(value: Float) =
        edit { it[Keys.SMARTSPACE_TEXT_SCALE] = value.coerceIn(MIN_SMARTSPACE_TEXT_SCALE, MAX_SMARTSPACE_TEXT_SCALE) }
    /** One of [LauncherSettings.WEATHER_ICON_STYLES]; anything else reads as the standard emoji. */
    suspend fun setWeatherIconStyle(value: String) = edit { it[Keys.WEATHER_ICON_STYLE] = value }
    /** The weather icon's size, whatever its style: one of [LauncherSettings.WEATHER_SIZES]; anything else reads
     *  as the standard one. The flag an older version reads ("large or not") is kept in step. */
    suspend fun setWeatherIconSize(value: String) = edit {
        it[Keys.WEATHER_ICON_SIZE] = value
        it[Keys.WEATHER_ICON_LARGE] = value == LauncherSettings.WEATHER_SIZE_LARGE || value == LauncherSettings.WEATHER_SIZE_XLARGE
    }

    // The glass panel behind the home grid.
    suspend fun setHomeGlassPanel(value: Boolean) = edit { it[Keys.HOME_GLASS_PANEL] = value }
    suspend fun setHomeGlassOpacity(value: Float) =
        edit { it[Keys.HOME_GLASS_OPACITY] = value.coerceIn(MIN_GLASS_OPACITY, MAX_GLASS_OPACITY) }

    /** Darkness of the themed status bar's scrim (0..1). */
    suspend fun setStatusBarScrimOpacity(value: Float) =
        edit { it[Keys.STATUS_BAR_SCRIM] = value.coerceIn(0f, 1f) }

    /** Every app key the settings refer to: hidden apps, custom labels and icons, drawer folders,
     *  the left-swipe and weather apps, both sides of the swipe-up pairings (see [APP_KEY_PREFS]; the
     *  dock is rows since 0.9.7). */
    suspend fun referencedAppKeys(): Set<String> {
        val keys = LinkedHashSet<String>()
        // Of every home profile: an app is the same app whichever profile is on. The shared settings come
        // with the first reading; each profile's own with its own. Of the profiles [renameAppKeys] then
        // writes to: this runs at every start of the home screen, and it is no reader that deletes, so
        // stores that cannot be listed leave it the profiles that are named, not a failure.
        for (prefs in listOf(dataStore.data.first()) + profiles?.valuesOfProfilesToCorrect().orEmpty()) {
            for (name in APP_KEY_PREFS) {
                val raw = prefs[stringPreferencesKey(name)] ?: continue
                rewriteAppKeys(name, raw) { keys += it; it }
            }
        }
        return keys
    }

    /** Replaces app keys per [renames] in every setting that refers to apps, in one write per home
     *  profile; a renamed entry that meets its new key collapses into it (see [rewriteAppKeys]). */
    suspend fun renameAppKeys(renames: Map<String, String>) {
        if (renames.isEmpty()) return
        val rename: (MutablePreferences) -> Unit = { p ->
            for (name in APP_KEY_PREFS) {
                val key = stringPreferencesKey(name)
                val raw = p[key] ?: continue
                p[key] = rewriteAppKeys(name, raw) { renames[it] ?: it }
            }
        }
        // What every profile shares (and, through the view, the own values of the profile that is on).
        edit(rename)
        // Then each profile's own drawer folders and left-swipe app, by its id: also the one that was on a
        // moment ago, for which this is the same change again, and a copy that is being made, whose values
        // are written before it is listed ([referencedAppKeys] reads the same profiles).
        profiles?.updateEveryProfile(rename)
    }

    /** Timestamp (epoch ms) of the last successful local file export; 0 if never. */
    val localLastBackupTime: Flow<Long> = dataStore.data.map { it[Keys.LOCAL_LAST_BACKUP] ?: 0L }

    /**
     * [localLastBackupTime] with the home profile it is of, from ONE reading of the settings: a screen that
     * names the profile beside the time takes both from here, and never pairs one profile's time with
     * another's name in the moment of a switch.
     */
    val localLastBackup: Flow<LastBackup> = dataStore.data
        .map { prefs ->
            val active = ProfiledPreferences.activeId(prefs)
            val listed = ProfiledPreferences.listed(prefs)
            val name = if (listed.size > 1) listed.first { it.id == active }.name else null
            LastBackup(active, prefs[Keys.LOCAL_LAST_BACKUP] ?: 0L, name)
        }
        .distinctUntilChanged()

    /**
     * Notes [timeMs] as the last export of the home profile [profileId], whether it is on or not: the file was
     * written after the profile's hold ended, and another profile may be on by now. Nothing is noted for a
     * profile that was deleted meanwhile.
     */
    suspend fun setLocalLastBackup(profileId: Long, timeMs: Long) {
        val view = profiles
        if (view == null) {
            edit { it[Keys.LOCAL_LAST_BACKUP] = timeMs }
        } else {
            view.updateListedProfile(profileId) { it[Keys.LOCAL_LAST_BACKUP] = timeMs }
        }
    }

    // --- First-run default layout + onboarding (device-local) ---
    suspend fun defaultLayoutSeededOnce(): Boolean = dataStore.data.first()[Keys.DEFAULT_LAYOUT_SEEDED] ?: false
    suspend fun setDefaultLayoutSeeded() = edit { it[Keys.DEFAULT_LAYOUT_SEEDED] = true }
    suspend fun onboardingDoneOnce(): Boolean = dataStore.data.first()[Keys.ONBOARDING_DONE] ?: false
    suspend fun setOnboardingDone() = edit { it[Keys.ONBOARDING_DONE] = true }
    /** "Not now" on the home screen's set-as-default card. */
    suspend fun dismissDefaultReminder() = edit { it[Keys.DEFAULT_REMINDER_DISMISSED] = true }

    /** One-time first-run freshness decision, persisted BEFORE any seeding writes so a mid-seed
     *  death can't flip a fresh install into an "updating user". Null = not decided yet. */
    suspend fun firstRunFreshOnce(): Boolean? =
        when (dataStore.data.first()[Keys.FIRST_RUN_FRESH]) {
            "yes" -> true
            "no" -> false
            else -> null
        }
    suspend fun setFirstRunFresh(fresh: Boolean) = edit { it[Keys.FIRST_RUN_FRESH] = if (fresh) "yes" else "no" }

    /** The dock as versions before 0.9.7 stored it: a favourites key list. Read once at start-up
     *  (and from an older backup file) to turn it into dock rows; empty once migrated. */
    suspend fun legacyDockFavorites(): List<String> =
        dataStore.data.first()[Keys.DOCK_FAVORITES]?.split("\n")?.filter { it.isNotEmpty() } ?: emptyList()

    /** Drops the favourites key list once its rows exist (see [legacyDockFavorites]). */
    suspend fun clearLegacyDockFavorites() = edit { it.remove(Keys.DOCK_FAVORITES) }

    /**
     * Snapshot of every persisted preference (name -> value) for backup.
     * Device-local bookkeeping keys are excluded so a restore never reimports another device's
     * state (this also keeps the ≤0.7.11 Drive/updater leftovers on an upgraded device out of new
     * exports); the volatile per-launch [AppUsageRepository.USAGE_KEY] is excluded because it is
     * device-local behavioural data, not worth carrying to a new phone.
     */
    suspend fun exportRaw(): Map<String, Any> {
        val values = dataStore.data.first()
        return values.asMap().entries
            // Automatic carries its remembered swatch itself. 1.3.0 ignores that key and uses opaque white.
            .filterNot { it.key == Keys.APP_LABEL_COLOR && values[AUTOMATIC_HOME_LABELS] != null }
            .filterNot { it.key.name in DEVICE_LOCAL_KEYS || it.key.name == AppUsageRepository.USAGE_KEY }
            // The list of home profiles and which one is on are this launcher's own bookkeeping: what
            // is exported is the settings of the profile that is on.
            .filterNot { it.key.name in HomeProfileKeys.RESERVED }
            .mapNotNull { (k, v) ->
                // A gallery image is a file on this phone: only icon-pack icons go in the backup.
                if (k.name in ICON_PREFS && v is String) {
                    serializeIcons(parseIcons(v).filterValues { it is CustomIcon.FromPack }).takeIf { it.isNotEmpty() }?.let { k.name to it }
                } else {
                    k.name to v
                }
            }
            .toMap()
    }

    /**
     * Replaces all preferences with [values]. Known keys are written only with their registered
     * type (see [BOOLEAN_KEYS]/[STRING_KEYS]/[FLOAT_KEYS]/[INT_KEYS]); JSON collapses Int/Float
     * into "number", so numeric values are coerced back by the registry; unknown keys fall back
     * to their JSON type.
     *
     * Device-local state (the local file-backup time, first-run/onboarding flags, batch-held
     * notification keys and usage stats) is snapshotted before the clear and re-applied afterward,
     * so restoring a backup never wipes this device's local state.
     */
    suspend fun importRaw(values: Map<String, Any>) {
        dataStore.edit { prefs ->
            // Snapshot device-local bookkeeping before clearing.
            val localLastBackup = prefs[Keys.LOCAL_LAST_BACKUP]
            val layoutSeeded = prefs[Keys.DEFAULT_LAYOUT_SEEDED]
            val onboardingDone = prefs[Keys.ONBOARDING_DONE]
            val reminderDismissed = prefs[Keys.DEFAULT_REMINDER_DISMISSED]
            val firstRunFresh = prefs[Keys.FIRST_RUN_FRESH]
            val heldNotifications = prefs[Keys.PEOPLE_HELD]
            // The picked sounds' file permissions belong to this phone (see DEVICE_LOCAL_KEYS).
            val lockSound = prefs[Keys.LOCK_SOUND_URI]
            val unlockSound = prefs[Keys.UNLOCK_SOUND_URI]
            val wallpaperHint = prefs[Keys.HOME_WALLPAPER_DARK_TEXT]
            val wallpaperArgb = prefs[Keys.HOME_WALLPAPER_ARGB]
            val chameleonLastArgb = prefs[Keys.CHAMELEON_LAST_ARGB]
            // Device-local usage stats aren't in the backup (see exportRaw) — preserve this device's.
            val appUsage = prefs[stringPreferencesKey(AppUsageRepository.USAGE_KEY)]
            // With them, while apps opened elsewhere are counted: the time Android's own record was read up
            // to, the app in front then and the launcher's own launches since. Cleared, the next read would
            // count openings a second time. And which switching-on the count is of, on or off: that number
            // only ever grows, so a read made for an earlier count is never taken for a later one. And the
            // moment the count began: without it a launch asked before that moment would be taken for one
            // of this count.
            val wasCounting = prefs[Keys.COUNT_SYSTEM_USAGE] ?: false
            val countingSince = prefs[longPreferencesKey(AppUsageRepository.COUNTING_SINCE_KEY)]
            val usageSyncedTo = prefs[longPreferencesKey(AppUsageRepository.SYSTEM_SYNC_KEY)]
            val ownLaunches = prefs[stringPreferencesKey(AppUsageRepository.OWN_LAUNCHES_KEY)]
            val usageFront = prefs[stringPreferencesKey(AppUsageRepository.SYSTEM_FRONT_KEY)]
            val countingPeriod = prefs[longPreferencesKey(AppUsageRepository.COUNTING_PERIOD_KEY)]
            // Gallery images are files on this phone (not in a backup): keep them for the apps, the
            // pinned shortcuts and the home folders the backup picks no icon for. Not for drawer folders: their ids come back
            // (max + 1), so the folder the backup has under an id may not be the one with the picture.
            // A picture left unused this way goes at the next start (CustomIconStore.deleteUnusedPictures).
            val localImages = ICON_PREFS.associateWith { name ->
                parseIcons(prefs[stringPreferencesKey(name)]).filter { (key, icon) ->
                    icon is CustomIcon.FromFile && !(name == Keys.FOLDER_ICONS.name && FolderIconKey.isDrawer(key))
                }
            }
            prefs.clear()
            for ((name, value) in values) {
                when {
                    // Device-local bookkeeping is excluded from export, but a hand-edited (or old,
                    // ≤0.7.11 Drive-era) file could smuggle a value in — never import these names.
                    name in DEVICE_LOCAL_KEYS || name == AppUsageRepository.USAGE_KEY -> Unit
                    // Nor the home profile bookkeeping: a file cannot say which profiles this launcher has.
                    name in HomeProfileKeys.RESERVED -> Unit
                    // Known keys are written ONLY with their registered type — a wrong-typed value
                    // in an edited/corrupted file would otherwise be stored under the same key name
                    // and crash every settings read with a ClassCastException.
                    name in BOOLEAN_KEYS -> if (value is Boolean) prefs[booleanPreferencesKey(name)] = value
                    name in STRING_KEYS -> if (value is String) prefs[stringPreferencesKey(name)] = value
                    name in FLOAT_KEYS -> if (value is Number) prefs[floatPreferencesKey(name)] = value.toFloat()
                    name == Keys.DOCK_TOP_SPACE.name || name == Keys.DOCK_SIDE_SPACE.name ->
                        if (value is Number) prefs[intPreferencesKey(name)] = LauncherSettings.dockSpace(value.toLong())
                    name == Keys.DRAWER_FOLDER_OPACITY.name ->
                        if (value is Number) prefs[Keys.DRAWER_FOLDER_OPACITY] = LauncherSettings.drawerFolderPercent(value.toLong())
                    name in INT_KEYS -> if (value is Number) prefs[intPreferencesKey(name)] = value.toInt()
                    // Unknown key (e.g. a newer version's setting) — fall back to the JSON type.
                    value is Boolean -> prefs[booleanPreferencesKey(name)] = value
                    value is String -> prefs[stringPreferencesKey(name)] = value
                    value is Number -> prefs[longPreferencesKey(name)] = value.toLong()
                }
            }
            // Re-apply device-local bookkeeping so this device's state is preserved.
            if (localLastBackup != null) prefs[Keys.LOCAL_LAST_BACKUP] = localLastBackup
            if (layoutSeeded != null) prefs[Keys.DEFAULT_LAYOUT_SEEDED] = layoutSeeded
            if (onboardingDone != null) prefs[Keys.ONBOARDING_DONE] = onboardingDone
            if (reminderDismissed != null) prefs[Keys.DEFAULT_REMINDER_DISMISSED] = reminderDismissed
            if (firstRunFresh != null) prefs[Keys.FIRST_RUN_FRESH] = firstRunFresh
            if (heldNotifications != null) prefs[Keys.PEOPLE_HELD] = heldNotifications
            if (lockSound != null) prefs[Keys.LOCK_SOUND_URI] = lockSound
            if (unlockSound != null) prefs[Keys.UNLOCK_SOUND_URI] = unlockSound
            if (wallpaperHint != null) prefs[Keys.HOME_WALLPAPER_DARK_TEXT] = wallpaperHint
            if (wallpaperArgb != null) prefs[Keys.HOME_WALLPAPER_ARGB] = wallpaperArgb
            if (chameleonLastArgb != null) prefs[Keys.CHAMELEON_LAST_ARGB] = chameleonLastArgb
            if (appUsage != null) prefs[stringPreferencesKey(AppUsageRepository.USAGE_KEY)] = appUsage
            // The count's bookkeeping stays only where the count goes on as it was. A file that turns the
            // switch on is the switch turned on: the count starts now.
            val counting = prefs[Keys.COUNT_SYSTEM_USAGE] ?: false
            if (countingPeriod != null) prefs[longPreferencesKey(AppUsageRepository.COUNTING_PERIOD_KEY)] = countingPeriod
            if (wasCounting && counting) {
                if (countingSince != null) prefs[longPreferencesKey(AppUsageRepository.COUNTING_SINCE_KEY)] = countingSince
                if (usageSyncedTo != null) prefs[longPreferencesKey(AppUsageRepository.SYSTEM_SYNC_KEY)] = usageSyncedTo
                if (ownLaunches != null) prefs[stringPreferencesKey(AppUsageRepository.OWN_LAUNCHES_KEY)] = ownLaunches
                if (usageFront != null) prefs[stringPreferencesKey(AppUsageRepository.SYSTEM_FRONT_KEY)] = usageFront
            } else {
                AppUsageRepository.countingSwitched(prefs, was = wasCounting, on = counting, now = System.currentTimeMillis())
            }
            for ((name, images) in localImages) {
                if (images.isEmpty()) continue
                val key = stringPreferencesKey(name)
                val restored = parseIcons(prefs[key])
                prefs[key] = serializeIcons(images.filterKeys { it !in restored } + restored)
            }
        }
    }

    /** Every stored preference exactly as it is, for [rollbackImport] (a failed restore's rollback;
     *  [importRaw] can't put back keys it doesn't know with their original types). */
    internal suspend fun snapshot(): Preferences = dataStore.data.first()

    /**
     * Undoes an [importRaw] whose layout write then failed: every key still holding the value the
     * import left ([imported]) goes back to its [before] value, or away. A key written since — the
     * notification listener saving a held notification meanwhile, say — keeps its newer value;
     * putting the whole old snapshot back silently discarded it.
     */
    internal suspend fun rollbackImport(before: Preferences, imported: Preferences) {
        dataStore.edit { prefs ->
            for (key in before.asMap().keys + imported.asMap().keys) {
                @Suppress("UNCHECKED_CAST")
                val k = key as Preferences.Key<Any>
                if (prefs[k] != imported[k]) continue
                val old = before[k]
                if (old == null) prefs.remove(k) else prefs[k] = old
            }
        }
    }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        dataStore.edit(block)
    }

    private object Keys {
        val DOCK_ENABLED = booleanPreferencesKey("dock_enabled")
        val DOCK_COLUMNS = intPreferencesKey("dock_columns")
        val HOME_COLUMNS = intPreferencesKey("home_columns")
        val HOME_ROWS = intPreferencesKey("home_rows")
        val DRAWER_COLUMNS = intPreferencesKey("drawer_columns")
        val SHOW_DRAWER_SEARCH = booleanPreferencesKey("show_drawer_search")
        val SWIPE_UP_DRAWER = booleanPreferencesKey("swipe_up_drawer")
        val SWIPE_DOWN_NOTIF = booleanPreferencesKey("swipe_down_notif")
        val DOCK_FAVORITES = stringPreferencesKey("dock_favorites")
        val HIDDEN_APPS = stringPreferencesKey("hidden_apps")
        val CUSTOM_LABELS = stringPreferencesKey("custom_labels")
        val CUSTOM_ICONS = stringPreferencesKey("custom_icons")
        val FOLDER_ICONS = stringPreferencesKey("folder_icons")
        val SHORTCUT_LABELS = stringPreferencesKey("shortcut_labels")
        val SHORTCUT_ICONS = stringPreferencesKey("shortcut_icons")
        val SWIPE_UP_APPS = stringPreferencesKey("swipe_up_apps")
        val SWIPE_DOWN_APPS = stringPreferencesKey("swipe_down_apps")
        val DRAWER_FOLDERS = stringPreferencesKey("drawer_folders")
        val SHOW_DOCK_LABELS = booleanPreferencesKey("show_dock_labels")
        val SHOW_HOME_LABELS = booleanPreferencesKey("show_home_labels")
        val SHOW_DRAWER_LABELS = booleanPreferencesKey("show_drawer_labels")
        val SHOW_HOME_FOLDER_NAMES = booleanPreferencesKey("show_home_folder_names")
        val SHOW_DRAWER_FOLDER_NAMES = booleanPreferencesKey("show_drawer_folder_names")
        val DOCK_OPACITY = floatPreferencesKey("dock_opacity")
        val DOCK_BOTTOM_SPACING = intPreferencesKey("dock_bottom_spacing")
        val DOCK_TOP_SPACE = intPreferencesKey("dock_top_space")
        val DOCK_SIDE_SPACE = intPreferencesKey("dock_side_space")
        val DOCK_DRAWER_BUTTON = stringPreferencesKey("dock_drawer_button")
        val DRAWER_OPEN_HAPTIC = booleanPreferencesKey("drawer_open_haptic")
        val CENTER_HOME_FOLDERS = booleanPreferencesKey("center_home_folders")
        val CLOCK_SHOW_DATE = booleanPreferencesKey("clock_show_date")
        val CLOCK_SHOW_ALARM = booleanPreferencesKey("clock_show_alarm")
        val CLOCK_SHOW_EVENTS = booleanPreferencesKey("clock_show_events")
        val CLOCK_DATE_FORMAT = stringPreferencesKey("clock_date_format")
        val DRAWER_FOLDER_COLOR = intPreferencesKey("drawer_folder_color")
        val DRAWER_FOLDER_OPACITY = intPreferencesKey("drawer_folder_opacity")
        val DRAWER_FOLDER_LABEL_COLOR = intPreferencesKey("drawer_folder_label_color")
        val FOLDER_LABEL_COLOR = intPreferencesKey("folder_label_color")
        val DRAWER_OPACITY = floatPreferencesKey("drawer_opacity")
        val SHOW_PAGE_INDICATOR = booleanPreferencesKey("show_page_indicator")
        val HOME_PAGE_MARKER = stringPreferencesKey("home_page_marker")
        val PAGE_SWITCH_SPEED = stringPreferencesKey("page_switch_speed")
        val FONT_FAMILY = stringPreferencesKey("font_family")
        val BASE_COLOUR = stringPreferencesKey("base_colour")
        val CHAMELEON_LAST_ARGB = intPreferencesKey("chameleon_last_argb")
        val INFINITE_SCROLL = booleanPreferencesKey("infinite_scroll")
        val WALLPAPER_SCROLL = booleanPreferencesKey("wallpaper_scroll")
        val CHARGING_ANIMATION = booleanPreferencesKey("charging_animation")
        val HIDE_PRIVATE_SPACE_LOCKED = booleanPreferencesKey("hide_private_space_locked")
        val FOLDER_SWIPE_FIRST_APP = booleanPreferencesKey("folder_swipe_first_app")
        val HIDE_HOME_APPS_FROM_DRAWER = booleanPreferencesKey("hide_home_apps_from_drawer")
        val WIDGET_INSET_LIKE_ICONS = booleanPreferencesKey("widget_inset_like_icons")
        val SHOW_NOTIF_DOTS = booleanPreferencesKey("show_notif_dots")
        val NOTIF_DOT_COUNT = booleanPreferencesKey("notif_dot_count")
        val NOTIF_DOT_SCALE = floatPreferencesKey("notif_dot_scale")
        val WIDGET_TONAL_BACKGROUND = booleanPreferencesKey("widget_tonal_background")
        val NOTIF_WIDGET_COUNT_STYLE = stringPreferencesKey("notif_widget_count_style")
        val USE_THEMED_ICONS = booleanPreferencesKey("use_themed_icons")
        val ICON_PACK = stringPreferencesKey("icon_pack_package")
        val ICON_SHAPE = stringPreferencesKey("icon_shape")
        val SEARCH_CONTACTS = booleanPreferencesKey("search_contacts")
        val LEFT_SWIPE_APP_KEY = stringPreferencesKey("left_swipe_app_key")
        val WEATHER_APP_KEY = stringPreferencesKey("weather_app_key")
        val DESKTOP_LOCKED = booleanPreferencesKey("desktop_locked")
        val DOUBLE_TAP_LOCK = booleanPreferencesKey("double_tap_lock")
        val LOCK_SOUNDS_ENABLED = booleanPreferencesKey("lock_sounds_enabled")
        val LOCK_SOUND_URI = stringPreferencesKey("lock_sound_uri")
        val UNLOCK_SOUND_URI = stringPreferencesKey("unlock_sound_uri")
        val DRAWER_KEYBOARD = booleanPreferencesKey("drawer_keyboard")
        val NEWEST_APPS = booleanPreferencesKey("newest_apps")
        val TWO_APP_ROWS = booleanPreferencesKey("two_app_rows")
        val SHOW_FREQUENT_APPS = booleanPreferencesKey("show_frequent_apps")
        val DRAWER_OPENS_AT_TOP = booleanPreferencesKey("drawer_opens_at_top")
        val DRAWER_SEARCH_AT_BOTTOM = booleanPreferencesKey("drawer_search_at_bottom")
        val COUNT_SYSTEM_USAGE = booleanPreferencesKey(AppUsageRepository.COUNTING_KEY)
        val SEARCH_HIDDEN_APPS = booleanPreferencesKey("search_hidden_apps")
        val SORT_DRAWER_FOLDERS = booleanPreferencesKey("sort_drawer_folders")
        val MIX_DRAWER_FOLDERS = booleanPreferencesKey("mix_drawer_folders")
        val FOLDER_COLUMNS = intPreferencesKey("folder_columns")
        val COLLAPSED_SETTINGS_SECTIONS = stringPreferencesKey("collapsed_settings_sections")
        val BLUR_BEHIND_DRAWER = booleanPreferencesKey("blur_behind_drawer")
        val DRAWER_BLUR_STRENGTH = floatPreferencesKey("drawer_blur_strength")
        val DRAWER_BACKGROUND_COLOR = intPreferencesKey("drawer_background_color")
        val DRAWER_PICTURE_DIM = floatPreferencesKey("drawer_picture_dim")
        val THEME_ALL_ICONS = booleanPreferencesKey("theme_all_icons")
        val LOCAL_LAST_BACKUP = longPreferencesKey("local_last_backup_time")
        val APP_LABEL_SCALE = floatPreferencesKey("app_label_scale")
        val ICON_SCALE = floatPreferencesKey("icon_scale")
        val DRAWER_ICON_SCALE = floatPreferencesKey("drawer_icon_scale")
        val LONG_PRESS_SCALE = floatPreferencesKey("long_press_scale")
        val ICON_SWIPE_DISTANCE = floatPreferencesKey("icon_swipe_distance")
        val HOME_WALLPAPER_DARK_TEXT = booleanPreferencesKey("home_wallpaper_dark_text")
        val HOME_WALLPAPER_ARGB = intPreferencesKey("home_wallpaper_argb")
        val AUTOMATIC_HOME_LABELS = intPreferencesKey("automatic_home_labels")
        val APP_LABEL_COLOR = intPreferencesKey("app_label_color")
        val DRAWER_LABEL_COLOR = intPreferencesKey("drawer_label_color")
        val TWO_LINE_HOME_LABELS = booleanPreferencesKey("two_line_home_labels")
        val TWO_LINE_DRAWER_LABELS = booleanPreferencesKey("two_line_drawer_labels")
        val SHOW_STATUS_BAR = booleanPreferencesKey("show_status_bar")
        val SHOW_WEATHER = booleanPreferencesKey("show_weather")
        val NETWORK_PLACE_NAMES = booleanPreferencesKey("network_place_names")
        val HIDE_SYSTEM_STATUS_BAR = booleanPreferencesKey("hide_system_status_bar")
        val HIDE_SYSTEM_NAVIGATION_BAR = booleanPreferencesKey("hide_system_navigation_bar")
        val FOLDER_SHOW_LABELS = booleanPreferencesKey("folder_show_labels")
        val FOLDER_ICON_SCALE = floatPreferencesKey("folder_icon_scale")
        val FOLDER_SPACING = floatPreferencesKey("folder_spacing")
        val FOLDER_BACKGROUND_COLOR = intPreferencesKey("folder_background_color")
        val FOLDER_BACKGROUND_OPACITY = floatPreferencesKey("folder_background_opacity")
        val SMARTSPACE_BACKGROUND_COLOR = intPreferencesKey("smartspace_background_color")
        val SMARTSPACE_BACKGROUND_OPACITY = floatPreferencesKey("smartspace_background_opacity")
        val SMARTSPACE_TEXT_SCALE = floatPreferencesKey("smartspace_text_scale")
        val WEATHER_ICON_STYLE = stringPreferencesKey("weather_icon_style")
        val WEATHER_ICON_LARGE = booleanPreferencesKey("weather_icon_large")
        val WEATHER_ICON_SIZE = stringPreferencesKey("weather_icon_size")
        val HOME_GLASS_PANEL = booleanPreferencesKey("home_glass_panel")
        val HOME_GLASS_OPACITY = floatPreferencesKey("home_glass_opacity")
        val STATUS_BAR_SCRIM = floatPreferencesKey("status_bar_scrim")
        val DEFAULT_LAYOUT_SEEDED = booleanPreferencesKey("default_layout_seeded")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val DEFAULT_REMINDER_DISMISSED = booleanPreferencesKey("default_reminder_dismissed")
        val FIRST_RUN_FRESH = stringPreferencesKey("first_run_fresh")
        val PEOPLE_PRIVACY = stringPreferencesKey("people_privacy")
        val PINNED_PEOPLE = stringPreferencesKey("pinned_people")
        val PEOPLE_ALIASES = stringPreferencesKey("people_aliases")
        val PEOPLE_BATCH_ENABLED = booleanPreferencesKey("people_batch_enabled")
        val PEOPLE_BATCH_TIMES = stringPreferencesKey("people_batch_times")
        val PEOPLE_SHOW_APPS = booleanPreferencesKey("people_show_apps")
        val PEOPLE_HELD = stringPreferencesKey("people_held_notifications")
        val HOME_PAGE = intPreferencesKey("home_page")
        val HOME_PAGE_COUNT = intPreferencesKey("home_page_count")
    }

    companion object {
        /** Present in Automatic and holds the remembered swatch. An older backup reader uses its ordinary white. */
        internal val AUTOMATIC_HOME_LABELS get() = Keys.AUTOMATIC_HOME_LABELS

        /** Valid range for the home/dock/drawer column counts (mirrors the settings steppers). */
        const val MIN_COLUMNS = 3
        const val MAX_COLUMNS = 7

        /** Valid range for an open folder's columns (mirrors the settings stepper). */
        const val MIN_FOLDER_COLUMNS = 3
        const val MAX_FOLDER_COLUMNS = 6

        /** Valid range for the home-grid row count (mirrors the settings stepper). */
        const val MIN_ROWS = 5
        const val MAX_ROWS = 10

        /** Valid range for the notification-dot scale slider. */
        const val MIN_DOT_SCALE = 0.6f
        const val MAX_DOT_SCALE = 1.8f

        /** Valid range for the app-label text-size slider. */
        const val MIN_LABEL_SCALE = 0.8f
        const val MAX_LABEL_SCALE = 1.6f

        /** Valid range for the icon-size slider. */
        const val MIN_ICON_SCALE = 0.8f
        const val MAX_ICON_SCALE = 1.3f

        /** Valid range for the long-press delay slider (a multiplier on the system timeout). */
        const val MIN_LONG_PRESS_SCALE = 0.5f
        const val MAX_LONG_PRESS_SCALE = 2.0f
        const val MIN_FOLDER_ICON_SCALE = 0.7f
        const val MAX_FOLDER_ICON_SCALE = 1.3f
        const val MIN_FOLDER_SPACING = 0.5f
        const val MAX_FOLDER_SPACING = 1.5f
        /** The least solid a folder's card can be: its icons must stay apart from the home screen behind. */
        const val MIN_CARD_OPACITY = 0.2f
        const val MIN_SMARTSPACE_TEXT_SCALE = 0.8f
        const val MAX_SMARTSPACE_TEXT_SCALE = 1.4f
        const val MIN_GLASS_OPACITY = 0.05f
        const val MAX_GLASS_OPACITY = 0.6f
        const val MIN_ICON_SWIPE_DISTANCE = 1.0f
        const val MAX_ICON_SWIPE_DISTANCE = 10.0f

        /** Valid range for the drawer blur strength slider (a multiplier on the 0.9.9 blur radius); the bottom is a
         *  tenth because a quarter still hid the wallpaper's detail on the owner's Pixel. */
        const val MIN_DRAWER_BLUR_STRENGTH = 0.1f
        const val MAX_DRAWER_BLUR_STRENGTH = 2.0f

        /** Preference keys whose value must be restored as Float (JSON loses the Int/Float distinction). */
        val FLOAT_KEYS = setOf(
            "dock_opacity", "drawer_opacity", "notif_dot_scale", "app_label_scale", "icon_scale", "drawer_icon_scale",
            "status_bar_scrim", "long_press_scale", "drawer_blur_strength", "drawer_picture_dim",
            "icon_swipe_distance", "folder_icon_scale", "folder_spacing", "folder_background_opacity",
            "smartspace_background_opacity", "smartspace_text_scale", "home_glass_opacity",
        )
        val INT_KEYS = setOf(
            "dock_top_space", "dock_side_space", "folder_label_color", "drawer_folder_color", "drawer_folder_opacity", "drawer_folder_label_color",
            "automatic_home_labels",
            "dock_columns", "dock_bottom_spacing", "home_columns", "home_rows", "drawer_columns", "app_label_color",
            "home_page", "home_page_count", "folder_columns", "drawer_background_color", "drawer_label_color",
            "folder_background_color", "smartspace_background_color",
        )

        /** Known boolean/string preference keys. importRaw writes a known key ONLY with its
         *  registered type — a wrong-typed value in an edited/corrupted backup would otherwise be
         *  stored under the same key name and crash every settings read with a ClassCastException. */
        val BOOLEAN_KEYS = setOf(
            "center_home_folders", "clock_show_date", "clock_show_alarm", "clock_show_events",
            "drawer_open_haptic",
            "dock_enabled", "show_drawer_search", "swipe_up_drawer", "swipe_down_notif", "folder_swipe_first_app",
            "hide_home_apps_from_drawer", "widget_inset_like_icons",
            "show_dock_labels", "show_home_labels", "show_drawer_labels", "show_page_indicator",
            "show_notif_dots", "notif_dot_count", "use_themed_icons", "search_contacts", "search_hidden_apps",
            "desktop_locked", "show_frequent_apps", "two_app_rows", "newest_apps", "drawer_keyboard", "drawer_opens_at_top", "drawer_search_at_bottom", "count_system_usage", "show_status_bar",
            "show_weather", "hide_system_status_bar", "double_tap_lock", "widget_tonal_background",
            "two_line_home_labels", "two_line_drawer_labels", "people_batch_enabled", "people_show_apps",
            "network_place_names", "infinite_scroll", "lock_sounds_enabled", "sort_drawer_folders",
            "show_home_folder_names", "show_drawer_folder_names", "mix_drawer_folders", "blur_behind_drawer",
            "theme_all_icons", "hide_system_navigation_bar", "folder_show_labels", "home_glass_panel",
            "weather_icon_large", "wallpaper_scroll", "hide_private_space_locked", "charging_animation",
        )
        val STRING_KEYS = setOf(
            "clock_date_format",
            "dock_drawer_button",
            "dock_favorites", "hidden_apps", "custom_labels", "drawer_folders",
            "notif_widget_count_style", "icon_pack_package", "left_swipe_app_key", "weather_app_key", "home_page_marker",
            "page_switch_speed", "collapsed_settings_sections", "font_family",
            "people_privacy", "pinned_people", "people_aliases", "people_batch_times",
            "custom_icons", "folder_icons", "shortcut_icons", "shortcut_labels", "swipe_up_apps", "swipe_down_apps", "weather_icon_style",
            "weather_icon_size",
            "base_colour", "icon_shape",
        )

        /** Preferences holding picked icons ("key\ticon" lines, see [CustomIcon.encode]). */
        val ICON_PREFS = setOf("custom_icons", "folder_icons", "shortcut_icons")

        private fun parseIcons(raw: String?): Map<String, CustomIcon> =
            raw?.split("\n")?.filter { it.isNotEmpty() }?.mapNotNull { line ->
                val i = line.indexOf('\t')
                if (i <= 0) null else CustomIcon.decode(line.substring(i + 1))?.let { line.substring(0, i) to it }
            }?.toMap() ?: emptyMap()

        private fun serializeIcons(icons: Map<String, CustomIcon>): String =
            icons.entries.joinToString("\n") { "${it.key}\t${it.value.encode()}" }

        /** Preferences whose values hold app keys ("package/class/userSerial", AppItem.key).
         *  `dock_favorites` is the dock of versions before 0.9.7, kept here so an older backup
         *  file's keys are remapped before they become dock rows. */
        val APP_KEY_PREFS = setOf(
            "dock_favorites", "hidden_apps", "custom_labels", "custom_icons", "drawer_folders", "left_swipe_app_key", "weather_app_key",
            "swipe_up_apps", "swipe_down_apps",
        )

        /** Every preference keyed by something that ends in a profile serial: the app keys above and the
         *  shortcut icons and names (`package/shortcutId/serial`, [ShortcutIconKey]), which a restore moves onto the
         *  restoring profile the same way. Not app keys: a shortcut id is not a launcher activity. */
        val PROFILE_KEYED_PREFS = APP_KEY_PREFS + setOf("shortcut_icons", "shortcut_labels")

        /**
         * Rewrites each app key inside the value [raw] of the [APP_KEY_PREFS] preference [name] with
         * [transform]; null drops that entry (a dock or hidden entry, a label line, a drawer-folder
         * member, the left-swipe or weather app, a swipe-up or swipe-down pairing when EITHER of its apps goes).
         * Duplicates a rewrite creates collapse into the first one.
         * Folders that end up empty stay (an empty drawer folder is a normal state), and any other
         * preference comes back unchanged.
         */
        fun rewriteAppKeys(name: String, raw: String, transform: (String) -> String?): String {
            val lines = raw.split("\n").filter { it.isNotEmpty() }
            return when (name) {
                "dock_favorites", "hidden_apps" -> lines.mapNotNull(transform).distinct().joinToString("\n")
                "custom_labels", "custom_icons", "shortcut_icons", "shortcut_labels" -> lines.mapNotNull { line ->
                    val tab = line.indexOf('\t')
                    if (tab <= 0) line else transform(line.substring(0, tab))?.let { it + line.substring(tab) }
                }.distinctBy { it.substringBefore('\t') }.joinToString("\n")
                "drawer_folders" -> lines.joinToString("\n") { line ->
                    val fields = line.split('\t')
                    if (fields.size <= 2) line
                    else (fields.take(2) + fields.drop(2).filter { it.isNotEmpty() }.mapNotNull(transform).distinct())
                        .joinToString("\t")
                }
                "left_swipe_app_key", "weather_app_key" -> if (raw.isBlank()) raw else transform(raw.trim()).orEmpty()
                // Both sides are app keys: the icon swiped and the app it opens.
                "swipe_up_apps", "swipe_down_apps" -> lines.mapNotNull { line ->
                    val tab = line.indexOf('\t')
                    if (tab <= 0) return@mapNotNull null
                    val icon = transform(line.substring(0, tab)) ?: return@mapNotNull null
                    val opens = transform(line.substring(tab + 1)) ?: return@mapNotNull null
                    "$icon\t$opens"
                }.distinctBy { it.substringBefore('\t') }.joinToString("\n")
                else -> raw
            }
        }

        /** Device-local bookkeeping keys excluded from an exported backup and never imported.
         *  The `drive_*`/`update_*` names are ≤0.7.11 leftovers (the Drive backup and in-app
         *  updater were removed in 0.7.12): upgraded devices still carry them in the DataStore and
         *  old backup files still contain them, so the names must stay blocked here. */
        val DEVICE_LOCAL_KEYS = setOf(
            "drive_backup_enabled", "drive_last_backup_time", "drive_last_backup_hash",
            "drive_failure_count", "local_last_backup_time",
            "drive_interval_days", "drive_wifi_only", "drive_charging_only",
            "auto_update_enabled", "update_last_check", "update_last_notified_version",
            "default_layout_seeded", "onboarding_done", "first_run_fresh", "people_held_notifications",
            AppUsageRepository.SYSTEM_SYNC_KEY, AppUsageRepository.OWN_LAUNCHES_KEY,
            AppUsageRepository.SYSTEM_FRONT_KEY, AppUsageRepository.COUNTING_PERIOD_KEY,
            AppUsageRepository.COUNTING_SINCE_KEY,
            "default_reminder_dismissed",
            // A picked lock/unlock sound is a content URI this phone holds a read grant for; another
            // phone could not play it.
            "lock_sound_uri", "unlock_sound_uri",
            // The wallpaper is this phone's; the colour taken from it means nothing on another.
            "chameleon_last_argb", "home_wallpaper_argb", "home_wallpaper_dark_text",
        )
    }
}
