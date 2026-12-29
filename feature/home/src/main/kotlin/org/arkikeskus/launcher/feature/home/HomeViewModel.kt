package org.arkikeskus.launcher.feature.home

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import org.arkikeskus.launcher.model.IconShape
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.drop
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.arkikeskus.launcher.data.AppRepository
import org.arkikeskus.launcher.data.CustomIconStore
import org.arkikeskus.launcher.data.FolderIconKey
import org.arkikeskus.launcher.data.ShortcutIconKey
import org.arkikeskus.launcher.data.RemainingPins
import org.arkikeskus.launcher.data.HomeLayoutRepository
import org.arkikeskus.launcher.data.HomeProfileGrid
import org.arkikeskus.launcher.data.NotificationBadgeRepository
import org.arkikeskus.launcher.data.PlaceResult
import org.arkikeskus.launcher.data.ShortcutPinLock
import org.arkikeskus.launcher.data.SettingsRepository
import org.arkikeskus.launcher.data.local.HomeItemEntity
import org.arkikeskus.launcher.data.profile.homeProfileContent
import org.arkikeskus.launcher.data.profile.HomeProfileRepository
import org.arkikeskus.launcher.data.profile.writingForHomeProfile
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.CustomIcon
import org.arkikeskus.launcher.model.HomeProfile
import org.arkikeskus.launcher.model.LauncherSettings
import org.arkikeskus.launcher.ui.AppLaunch
import org.arkikeskus.launcher.ui.AppShortcuts
import org.arkikeskus.launcher.ui.DragSource
import org.arkikeskus.launcher.ui.HomeNotice
import org.arkikeskus.launcher.ui.launchSettingsWrite
import javax.inject.Inject

/** How long the themed status bar stays blanked after a heads-up post; SystemUI auto-dismisses a
 *  heads-up notification after ~5 s (its default decay) plus a hide animation, and we have no
 *  un-pin signal, so we time it out past that. 6 s left the system bar's dismissal animation
 *  overlapping our re-shown bar for ~1 s on a real WhatsApp heads-up (Pixel 8a, Android 17). */

/** Default grid footprint of the built-in smartspace widget (clamped to the column count). */
const val SMARTSPACE_DEFAULT_SPAN_X = 4
const val SMARTSPACE_DEFAULT_SPAN_Y = 2

/** Smallest allowed smartspace size — below 3 columns the clock + event row no longer fit. */
const val SMARTSPACE_MIN_SPAN_X = 3

/** Edit-frame default width of the built-in notifications widget (the picker ADDS it full-width —
 *  a narrower footprint can't center its icon group on an odd column count). */
const val NOTIFICATIONS_DEFAULT_SPAN_X = 4

/** Smallest allowed notifications-widget width — one icon + the overflow chip still fit. */
const val NOTIFICATIONS_MIN_SPAN_X = 2

/** Default AND minimum footprint of the built-in battery widget — app-icon sized. */
const val BATTERY_SPAN = 1

/** The people widget defaults to a few rows of tiles; the user stretches it to the whole grid. */
const val PEOPLE_DEFAULT_SPAN_Y = 3

/** Narrowest people widget: two quiet tiles, or one tile with content. */
const val PEOPLE_MIN_SPAN_X = 2

/** A page-menu operation's result when storage refused it (the layout is left as it was). */
internal const val PAGE_FAILED = -2

/** A page operation asked for by a screen whose home profile is not the one that is on any more: nothing was
 *  done, and there is nothing to say (the screen is about to show the other profile). */
internal const val PAGE_NOT_SHOWN = -3

/** Something placed at a free cell on a home page — an app shortcut or a folder. */
sealed interface HomeEntry {
    val page: Int
    val cellX: Int
    val cellY: Int
}

/** A visible icon a folder drop can address by row. */
internal val HomeEntry.folderDropTargetId: Long?
    get() = when (this) {
        is PlacedApp -> rowId
        is PlacedShortcut -> rowId
        is PlacedFolder -> id
        else -> null
    }

val HomeUiState.drawnDockIds: List<Long> get() = dockEntries.map { it.rowId }

internal fun HomeUiState.shortcutByRow(id: Long): PlacedShortcut? {
    for (entry in dockEntries) {
        if (entry is DockShortcut && entry.rowId == id) return entry.shortcut
        if (entry is DockFolder) entry.folder.shortcutChild(id)?.let { return it }
    }
    for (entry in entries) {
        if (entry is PlacedShortcut && entry.rowId == id) return entry
        if (entry is PlacedFolder) entry.shortcutChild(id)?.let { return it }
    }
    return null
}

private fun PlacedFolder.shortcutChild(id: Long) =
    (children.find { it.rowId == id } as? FolderChild.Shortcut)?.shortcut

/** An app placed at a free cell on a home page. */
data class PlacedApp(
    val app: AppItem,
    override val page: Int,
    override val cellX: Int,
    override val cellY: Int,
    val rowId: Long = 0,
) : HomeEntry

/** A folder with its resolved children in stored order, on the grid or in the dock. */
data class PlacedFolder(
    val id: Long,
    val name: String,
    val children: List<FolderChild>,
    override val page: Int,
    override val cellX: Int,
    override val cellY: Int,
    /** The icon the user picked for the folder, shown in place of its preview; null = the preview. */
    val icon: CustomIcon? = null,
    /** Includes temporarily unresolved children, for the deletion confirmation. */
    val containsShortcuts: Boolean = children.any { it is FolderChild.Shortcut },
) : HomeEntry {
    val apps: List<AppItem> = children.filterIsInstance<FolderChild.App>().map { it.app }
}

sealed interface FolderChild {
    val rowId: Long
    val label: String

    data class App(override val rowId: Long, val app: AppItem) : FolderChild {
        override val label get() = app.label
    }

    data class Shortcut(val shortcut: PlacedShortcut) : FolderChild {
        override val rowId get() = shortcut.rowId
        override val label get() = shortcut.label
    }
}

/** A pinned deep shortcut placed at a free cell ([rowId] is the home_items row, used to move/remove).
 *  [enabled] is false while the app has it disabled ([disabledMessage] is the app's reason, if any).
 *  [customIcon] is the icon the user picked for it in place of [icon] (issue #23), filed under [iconKey]. */
data class PlacedShortcut(
    val rowId: Long,
    val packageName: String,
    val shortcutId: String,
    val userSerial: Long,
    val label: String,
    val icon: ImageBitmap?,
    val enabled: Boolean,
    val disabledMessage: String?,
    override val page: Int,
    override val cellX: Int,
    override val cellY: Int,
    val customIcon: CustomIcon? = null,
) : HomeEntry {
    val iconKey: String get() = ShortcutIconKey.of(packageName, shortcutId, userSerial)
}

/** Issue #23: the icon picked for a shortcut leaves with its last copy on home; another copy of the same
 *  shortcut still pinned ([remaining], the ids left for its package after the removal) keeps it. */
internal fun shortcutIconStaysAfterRemoval(removedShortcutId: String, remaining: RemainingPins?): Boolean =
    remaining != null && removedShortcutId in remaining.shortcutIds

/** A bound app widget placed at a home cell, occupying [spanX]×[spanY] cells. */
data class PlacedWidget(
    val rowId: Long,
    val appWidgetId: Int,
    val provider: ComponentName,
    override val page: Int,
    override val cellX: Int,
    override val cellY: Int,
    val spanX: Int,
    val spanY: Int,
) : HomeEntry

/**
 * A restored widget whose device-local `appWidgetId` isn't bound on this device yet. Rendered as a
 * tap-to-set-up placeholder occupying [spanX]×[spanY] cells until the user re-binds it (see the restore
 * flow in HomeScreen). Its row already carries the [provider] and spans from the backup.
 */
data class PendingWidget(
    val rowId: Long,
    val provider: ComponentName,
    override val page: Int,
    override val cellX: Int,
    override val cellY: Int,
    val spanX: Int,
    val spanY: Int,
) : HomeEntry

/** A built-in launcher widget ([type] — smartspace or notifications), occupying [spanX]×[spanY]. */
data class PlacedBuiltin(
    val rowId: Long,
    val type: String,
    override val page: Int,
    override val cellX: Int,
    override val cellY: Int,
    val spanX: Int,
    val spanY: Int,
) : HomeEntry

/** A dock slot's content: an app, a pinned shortcut or a folder, [rowId] being its home_items row (the dock's order key). */
sealed interface DockEntry {
    val rowId: Long
}

sealed interface DockIcon : DockEntry

/** An app in a dock slot. */
data class DockApp(override val rowId: Long, val app: AppItem) : DockIcon

/** A pinned shortcut in a dock slot, including its resolved icon and enabled state. */
data class DockShortcut(val shortcut: PlacedShortcut) : DockIcon {
    override val rowId: Long get() = shortcut.rowId
}

/** A folder in a dock slot: [folder] at page [DOCK_PAGE], cellX = the slot, so the same card,
 *  icon and rename paths serve it as a home folder. */
data class DockFolder(val folder: PlacedFolder) : DockEntry {
    override val rowId: Long get() = folder.id
}

/** The [PlacedFolder.page] of a folder that sits in the dock, not on a home page. */
const val DOCK_PAGE = -1

data class HomeUiState(
    val settings: LauncherSettings = LauncherSettings(),
    /** The dock's slots in order, cut to the dock's columns (rows past them are a hidden tail). */
    val dockEntries: List<DockEntry> = emptyList(),
    val entries: List<HomeEntry> = emptyList(),
    val pageCount: Int = 1,
    /** The page HOME returns to, clamped to the pages that exist. */
    val homePage: Int = 0,
    /** Pages with any stored row on them — including rows that resolved to nothing (an uninstalled
     *  shortcut's), which [entries] leaves out but the page menu must still treat as occupied. */
    val occupiedPages: Set<Int> = emptySet(),
    val badges: Map<String, Int> = emptyMap(),
    /** "Swipe up opens": by the key of an app icon (home grid or dock), the installed app a swipe up
     *  on it opens — a choice whose app is gone is left out, so the icon keeps the usual swipe. */
    val swipeUpTargets: Map<String, AppItem> = emptyMap(),
    /** "Swipe down opens": the same for a swipe down on the icon. */
    val swipeDownTargets: Map<String, AppItem> = emptyMap(),
    /** Every app that can be put on the home screen (none of the private space's): what a folder's
     *  "Add apps" list picks from. */
    val apps: List<AppItem> = emptyList(),
    val placedKeys: Set<String> = emptySet(),
    /** False for the placeholder shown before settings and the layout have been read. */
    val loaded: Boolean = false,
    /** The home profile everything above is of: the settings, the rows and the folders' icons alike. */
    val homeProfileId: Long = HomeProfile.FIRST_ID,
    val profiles: List<HomeProfile> = emptyList(),
)

/** The apps the editor's "Add apps" list offers for [folder]: every app it does not hold yet, by name. */
internal fun folderCandidates(apps: List<AppItem>, folder: PlacedFolder): List<AppItem> {
    val held = folder.apps.mapTo(HashSet()) { it.key }
    return apps.filter { it.key !in held }.sortedBy { it.label.lowercase() }
}

/** The "Swipe up opens" choices that still resolve: the icon's key to the installed app it opens. */
internal fun resolveSwipeUpTargets(choices: Map<String, String>, byKey: Map<String, AppItem>): Map<String, AppItem> =
    choices.mapNotNull { (icon, opens) -> byKey[opens]?.let { icon to it } }.toMap()

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val appRepository: AppRepository,
    private val homeLayoutRepository: HomeLayoutRepository,
    notificationBadgeRepository: NotificationBadgeRepository,
    private val signalMonitor: org.arkikeskus.launcher.launcher.system.SignalMonitor,
    private val customIcons: CustomIconStore,
    private val homeProfiles: HomeProfileRepository,
) : ViewModel() {

    private val switchingFrom = MutableStateFlow<Long?>(null)
    val homeSwitchSource: StateFlow<Long?> = switchingFrom
    private val completedSwitch = MutableStateFlow<Long?>(null)
    val homeSwitchFinishedAt: StateFlow<Long?> = completedSwitch
    private class HomeSwitches(val source: Long, var accepted: Long = source, var queued: Int = 0)
    private var switches: HomeSwitches? = null
    private val switchOrder = Mutex()
    private val switchMessages = Channel<Int>(Channel.BUFFERED)
    val homeSwitchMessages = switchMessages.receiveAsFlow()

    fun switchFromHome(source: Long, target: Long): Job {
        val sequence = switches?.takeIf { it.source == source } ?: HomeSwitches(source).also { switches = it }
        sequence.queued++
        switchingFrom.value = source
        completedSwitch.value = null
        return viewModelScope.launch {
            switchOrder.withLock {
                when (homeProfiles.switchFromHome(source, target, sequence.accepted)) {
                    HomeProfileRepository.Switch.Done -> sequence.accepted = target
                    HomeProfileRepository.Switch.Missing -> switchMessages.send(R.string.profile_switch_missing)
                    HomeProfileRepository.Switch.Failed -> switchMessages.send(R.string.profile_switch_refused)
                    HomeProfileRepository.Switch.Stale -> if (switches === sequence) endHomeSwitch()
                }
                sequence.queued--
                if (sequence === switches && sequence.queued == 0) completedSwitch.value = sequence.accepted
            }
        }
    }

    /** A screen that left must not lend its previous frame to a later switch made in Settings. */
    fun endHomeSwitch() {
        switches = null
        completedSwitch.value = null
        switchingFrom.value = null
    }

    private val _notices = Channel<HomeNotice>(Channel.BUFFERED)

    /** One-shot notices for the screen to show, each delivered once (see [HomeNotice]). */
    val notices: Flow<HomeNotice> = _notices.receiveAsFlow()

    /**
     * The home profile that was left because its own values could not be read (another one came on in its
     * place), for as long as the screen has not shown the user so ([profileNoticeShown]); null otherwise. Not
     * one of [notices]: those live in this view model's queue and go with it, and this one is owed to the
     * user by whichever screen is next there to show it.
     */
    val leftHomeProfile: Flow<Long?> = settingsRepository.leftHomeProfile

    /** The screen has shown the user that the home profile [profileId] was left ([leftHomeProfile]). */
    fun profileNoticeShown(profileId: Long) = settingsRepository.toldOfLeftHomeProfile(profileId)

    /** True while the first-run intro should cover the home screen (fresh installs only). */
    private val _showOnboarding = kotlinx.coroutines.flow.MutableStateFlow(false)
    val showOnboarding: StateFlow<Boolean> = _showOnboarding

    // Declared BEFORE init on purpose: viewModelScope is Main.immediate and the ViewModel is built on
    // the main thread, so the collectors in init run synchronously inside the constructor up to their
    // first suspension. A shortcut batch that pooled in the repository while no ViewModel existed is
    // handed over right there, and anything declared after init would still be null at that point.

    /** Resolved pinned shortcuts: filled from the uiState combine, invalidated by the collectors in init. */
    private val shortcutCache = PinnedShortcutCache()

    /** (package, profile serial) of every shortcut pinned on home, for skipping irrelevant shortcut events:
     *  in EVERY home profile, since the clean-up an event leads to reaches every profile too, and a profile
     *  that is not showing would otherwise keep the row of a shortcut its app took away. */
    private val pinnedShortcutOwners: StateFlow<Set<Pair<String, Long>>> = homeLayoutRepository.shortcutOwners
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    init {
        viewModelScope.launch {
            try {
                finishFirstStart()
            } catch (failure: IOException) {
                Log.w("HomeViewModel", "First-start setup will resume on the next start", failure)
            }
        }
        viewModelScope.launch {
            appRepository.shortcutAccess.drop(1).collect {
                shortcutCache.clear()
                val owners = pinnedShortcutOwners.value
                if (owners.isNotEmpty()) withPinCleanup(pruneCopies = true) {
                    for ((pkg, serial) in owners) homeLayoutRepository.removeMissingShortcuts(pkg, serial)
                }
            }
        }
        // A package update can change a pinned shortcut's label/icon; drop its cached resolutions
        // so the uiState combine re-resolves them. Batches: the events of a burst pool up in the
        // repository instead of overflowing a buffer.
        viewModelScope.launch {
            appRepository.packageEvents.collect { packages -> packages.forEach(shortcutCache::invalidate) }
        }
        // So can the app itself at any time (a new name or photo, disabling or removing one), as
        // Launcher3's ShortcutsChangedTask handles. Most of these events come from apps with nothing
        // pinned on home (chat apps re-publish on every message) and are skipped. The rest arrive in
        // batches: the lock below is held through a whole restore, and the changes of that time
        // pool up in the repository instead of overflowing a buffer.
        viewModelScope.launch {
            appRepository.shortcutChanges.collect { owners ->
                val onHome = shortcutCache.shortcutsChanged(owners, pinnedShortcutOwners.value)
                if (onHome.isEmpty()) return@collect
                withPinCleanup {
                    onHome.forEach { homeLayoutRepository.removeMissingShortcuts(it.first, it.second) }
                }
            }
        }
        // Ghost-row hygiene: an uninstalled app's home rows never render but still occupy their
        // cells, silently blocking placement/resizes/moves with no visible reason. Delete them on
        // the uninstall event, and sweep once per launch for uninstalls the launcher slept through.
        // A removal may be handled late — it pools for a ViewModel created later, after the activity
        // was destroyed behind Settings — and by then the app can be back: reinstalled, with a
        // shortcut pinned through the confirmation, which runs without a ViewModel. So rows go only
        // while the app is still gone; the check is fail-safe (an app it cannot judge keeps its rows).
        // The dock row goes with the home rows (Launcher3 drops hotseat items on uninstall too): a
        // slot kept for a gone app showed empty, the user filled it, and when the app came back the
        // dock ran past the column cap: the last icon fell off the dock, and off home.
        viewModelScope.launch {
            appRepository.packageRemovals.collect { removed ->
                removed.forEach { (pkg, serial) ->
                    withContext(Dispatchers.IO) {
                        ShortcutPinLock.withLockIf({ !appRepository.isAppInstalled(pkg, serial) }) {
                            commitPinRemoval { homeLayoutRepository.removeAppRowsForPackage(pkg, serial) }
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            appRepository.apps.first { it.isNotEmpty() } // let the app providers settle on a cold start
            withPinCleanup(pruneCopies = true) {
                homeLayoutRepository.removeStaleAppRows(appRepository::isAppInstalled)
            }
            appRepository.followRenamedActivitiesInSettings()
        }
    }

    // First-run experience, decided ONCE per install: on an empty home surface, seed the
    // smartspace widget + the default dock (phone/messages/Settings/browser/camera) and show
    // the intro. Device-local flags so removing items never re-seeds, and updating users
    // (non-empty home) get the flags silently without any of it.
    //
    // All of it is the ORIGINAL home screen's: the first profile's, named around every layout call
    // and every setting below, whichever profile is on. Settings can be opened before the home screen
    // ever starts (Android's screensaver settings lead there), and a profile made and switched to in
    // it was "the home" this ran for: the profile the user had made as an empty one got the clock,
    // the first profile stayed empty, and the seed was marked done for the install.
    //
    // And whether there IS a first profile is looked at in the step that writes its rows, under the hold
    // a deletion takes ([inTheOriginalHome]). Looked at once, before the wait for the app list, a first
    // profile deleted in Settings during that wait still got the dock's rows: rows under an id the list
    // no longer had, shown by no profile and found by the next restore as a home screen nobody is
    // listed for. The old dock's rows were written without the look at all.
    private suspend fun finishFirstStart() {
        val original = HomeProfile.FIRST_ID
        // Versions before 0.9.7 kept the dock as a favourites key list: rows first, the key
        // only once they exist (a death in between re-runs this, and the rows are skipped). With
        // the first profile gone there is no home screen for that dock: the key goes, no rows.
        val legacyDock = settingsRepository.legacyDockFavorites()
        if (legacyDock.isNotEmpty()) {
            inTheOriginalHome(original) { homeLayoutRepository.migrateDockFavorites(legacyDock) }
            settingsRepository.clearLegacyDockFavorites()
        }
        val seeded = settingsRepository.defaultLayoutSeededOnce()
        val onboarded = settingsRepository.onboardingDoneOnce()
        if (seeded && onboarded) return
        // Decide freshness ONCE and persist the decision BEFORE any seeding writes: a death
        // mid-seed leaves the home non-empty, which must not flip a fresh install into an
        // "updating user" on the retry (dock never seeded, intro never shown).
        val fresh = settingsRepository.firstRunFreshOnce() ?: run {
            val decided = homeLayoutRepository.inProfile(original) { homeLayoutRepository.isHomeEmpty() }
            settingsRepository.setFirstRunFresh(decided)
            decided
        }
        if (!seeded) {
            if (fresh) {
                // Idempotent on a retry: the widget only while home is still empty, the dock
                // only while the favorites are still empty. Two steps, each with its own look at
                // the first profile: the clock is there at once, and the dock when the app list is.
                inTheOriginalHome(original) { grid ->
                    if (homeLayoutRepository.isHomeEmpty()) {
                        // Full width so the centered clock sits in the middle of the screen.
                        homeLayoutRepository.addBuiltin(
                            HomeItemEntity.BUILTIN_SMARTSPACE,
                            grid.homeColumns, SMARTSPACE_DEFAULT_SPAN_Y, grid.homeColumns, grid.homeRows,
                        )
                    }
                }
                // The app list needs a beat on a cold start; a fresh device always has apps. Waited
                // for with nothing held: everything that needs the profile would wait with it. And
                // waited for only while there is a first profile to seed a dock for: with no such
                // profile, now or at any moment of the wait, it ends with no apps (null). It would
                // otherwise end only when Android lists an app, and with an app list that stays
                // empty the seed's mark and the intro would wait for good.
                val apps = merge<List<AppItem>?>(
                    appRepository.apps.filter { it.isNotEmpty() },
                    settingsRepository.homeProfileListed(original).filter { listed -> !listed }.map { null },
                ).first()
                if (apps != null) {
                    val dockKeys = resolveDefaultDockKeys(context, apps)
                    // Looked for again, under the hold: the profile can have been deleted since.
                    inTheOriginalHome(original) { grid ->
                        if (dockKeys.isNotEmpty() && homeLayoutRepository.isDockEmpty()) {
                            val byKey = apps.associateBy { it.key }
                            // Size first: if storage refuses the change, the empty dock can be retried.
                            if (dockKeys.size > grid.dockColumns) {
                                settingsRepository.setDockColumnsOf(original, dockKeys.size)
                            }
                            homeLayoutRepository.seedDock(dockKeys.mapNotNull { byKey[it] })
                        }
                    }
                }
            }
            settingsRepository.setDefaultLayoutSeeded()
        }
        if (!onboarded) {
            if (fresh) _showOnboarding.value = true else settingsRepository.setOnboardingDone()
        }
    }

    /** Closes the first-run intro (finished or skipped) and never shows it again. */
    fun finishOnboarding() {
        _showOnboarding.value = false
        viewModelScope.launchSettingsWrite(::notify) { settingsRepository.setOnboardingDone() }
    }

    /** Contacts granted in the intro → also enable the drawer's contact search (its whole point). */
    fun onContactsPermissionGranted() =
        viewModelScope.launchSettingsWrite(::notify) { settingsRepository.setSearchContacts(true) }

    /** Phone-state granted in the intro → restart the telephony callbacks so the network
     *  generation label appears without waiting for a process restart. */
    fun onPhonePermissionGranted() = signalMonitor.onPermissionsChanged()

    /** Called on every home resume: catches a READ_PHONE_STATE grant made outside onboarding
     *  (Settings ▸ Luvat, system app info), which has no callback into the monitor. Cheap no-op
     *  when the grant state hasn't changed. */
    fun refreshPhonePermission() = signalMonitor.refreshPermission()

    fun refreshShortcutAccess() = viewModelScope.launch { appRepository.refreshShortcutAccess() }

    /**
     * True for a short window after a heads-up-worthy notification is posted, while the system
     * transiently reveals its own status bar over the launcher. HomeScreen blanks the themed status bar
     * during it so the two don't overlap (the reveal is not dispatched as a WindowInsets change, so this
     * NotificationListener-fed signal is the only way to detect it).
     */
    val headsUpActive: StateFlow<Boolean> = notificationBadgeRepository.headsUpActive
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), false)

    /**
     * The home profile that is on; null until it has been read. Followed from the start and for as long as
     * this lives, also while nobody watches [uiState]: [uiState] stops following when the screen is not
     * shown and then stays as it last was, so after a switch made elsewhere (the launcher's Settings) the
     * screen can tell by this that the state it still holds is of the profile that left.
     */
    val activeHomeProfileId: StateFlow<Long?> = settingsRepository.homeProfileId
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var shortcutSaves: Job? = null

    internal suspend fun awaitShortcutSaves() { shortcutSaves?.join() }

    /** Resolve once per identity and query once per publisher. Disk comparison and writes never
     * hold up a frame. Only a missing live name or image needs a disk read before drawing. */
    private suspend fun resolveShortcuts(
        rows: List<HomeItemEntity>,
        shape: IconShape,
        apps: List<AppItem>,
    ): Map<Long, AppShortcuts.Resolved> {
        val result = HashMap<Long, AppShortcuts.Resolved>()
        val pins = rows.filter { it.isShortcut }
        if (pins.isEmpty()) return result
        val pending = pins.groupBy { row ->
            PinnedShortcutCache.Key(
                row.packageName, row.shortcutId!!, row.userSerial, shape,
                publisherListed = apps.any { it.userSerial == row.userSerial && it.packageName == row.packageName },
            )
        }.filter { (key, members) ->
            val cached = shortcutCache[key]
            if (cached != null) members.forEach { result[it.id] = cached }
            cached == null
        }
        if (pending.isEmpty()) return result
        val writes = mutableListOf<suspend () -> Unit>()
        withContext(Dispatchers.IO) {
            val groups = pending.keys.groupBy { it.packageName to it.userSerial }
            for ((owner, keys) in groups) {
                val (pkg, serial) = owner
                val epoch = shortcutCache.epoch(pkg)
                val shown = appRepository.homeShortcuts(pkg, serial, keys.map { it.shortcutId }, apps)
                for (key in keys) {
                    if (key.shortcutId !in shown) continue
                    val members = pending.getValue(key)
                    val row = members.first()
                    val info = shown[key.shortcutId]
                    val value = AppShortcuts.resolve(context, pkg, serial, info, shape) {
                        homeLayoutRepository.shortcutCopy(row)?.let { it.label to it.picture.asImageBitmap() }
                    }
                    // A publication during lookup schedules a retry. Keep this frame drawn,
                    // but do not let the old answer populate either cache.
                    members.forEach { result[it.id] = value }
                    shortcutCache.put(key, value, epoch)
                    if (epoch != shortcutCache.epoch(pkg)) continue
                    val picture = value.icon
                    if (info != null && picture != null) writes += {
                        homeLayoutRepository.saveShortcutCopy(row, value.label, picture.asAndroidBitmap()) {
                            shortcutCache.epoch(pkg) == epoch
                        }
                    }
                }
            }
        }
        if (writes.isNotEmpty()) {
            val previous = shortcutSaves
            shortcutSaves = viewModelScope.launch(Dispatchers.IO) {
                previous?.join()
                writes.forEach { it() }
            }
        }
        return result
    }

    val uiState: StateFlow<HomeUiState> = combine(
        // The settings, the rows and the folders' icons of ONE home profile: around a switch the three are
        // for a moment of two profiles, and such a combination never gets here ([homeProfileContent]).
        // A new cache generation re-runs this with the same rows, re-resolving what was invalidated.
        homeProfileContent(settingsRepository, homeLayoutRepository).combine(shortcutCache.generation) { content, _ -> content },
        appRepository.apps,
        settingsRepository.shortcutChoices,
        notificationBadgeRepository.badges,
        settingsRepository.swipeUpApps.combine(settingsRepository.swipeDownApps) { up, down -> up to down },
    ) { content, apps, (shortcutIcons, shortcutLabels), badges, (swipeUpApps, swipeDownApps) ->
        val settings = content.settings
        val homeItems = content.layout.items
        val folderIcons = content.folderIcons
        val byKey = apps.associateBy { it.key }
        // Children grouped by their folder id, kept in stored order.
        val childrenByFolder = homeItems
            .filter { it.containerId != HomeItemEntity.HOME && it.containerId != HomeItemEntity.DOCK }
            .groupBy { it.containerId }
        val resolvedShortcuts = resolveShortcuts(homeItems, settings.iconShape, apps)
        fun shortcut(row: HomeItemEntity): PlacedShortcut? {
            val id = row.shortcutId ?: return null
            val resolved = resolvedShortcuts[row.id] ?: return null
            val key = ShortcutIconKey.of(row.packageName, id, row.userSerial)
            return PlacedShortcut(row.id, row.packageName, id, row.userSerial, shortcutLabels[key] ?: resolved.label, resolved.icon,
                resolved.enabled, resolved.disabledMessage, row.page, row.cellX, row.cellY,
                shortcutIcons[key])
        }
        fun folder(row: HomeItemEntity, page: Int): PlacedFolder {
            val members = childrenByFolder[row.id].orEmpty()
            val appKeys = HashSet<String>()
            val children = members.mapNotNull { child ->
                when {
                    child.isShortcut -> shortcut(child)?.let(FolderChild::Shortcut)
                    child.isApp && appKeys.add(child.key) -> byKey[child.key]?.let { FolderChild.App(child.id, it) }
                    else -> null
                }
            }
            return PlacedFolder(row.id, row.folderName.orEmpty(), children, page, row.cellX, row.cellY,
                folderIcons[FolderIconKey.home(row.id)], members.any { it.isShortcut })
        }
        // The dock: its rows in slot order, an app that no longer resolves skipped, cut to the columns.
        val dockEntries = homeItems
            .filter { it.containerId == HomeItemEntity.DOCK }
            .sortedWith(compareBy({ it.page }, { it.cellY }, { it.cellX }))
            .mapNotNull { row ->
                when {
                    row.isShortcut -> shortcut(row)?.let(::DockShortcut)
                    row.isFolder -> DockFolder(folder(row, DOCK_PAGE))
                    row.isApp -> byKey[row.key]?.let { DockApp(row.id, it) }
                    else -> null
                }
            }
            .take(settings.dockColumns)
        val entries = homeItems
            .filter { it.containerId == HomeItemEntity.HOME }
            .mapNotNull { row ->
                when {
                    row.isBuiltin -> PlacedBuiltin(
                        rowId = row.id,
                        type = row.builtinType!!,
                        page = row.page, cellX = row.cellX, cellY = row.cellY,
                        spanX = row.spanX, spanY = row.spanY,
                    )
                    row.isFolder -> folder(row, row.page)
                    row.isShortcut -> shortcut(row)
                    row.isWidget -> {
                        ComponentName.unflattenFromString(row.widgetProvider.orEmpty())?.let { provider ->
                            PlacedWidget(
                                rowId = row.id,
                                appWidgetId = row.appWidgetId!!,
                                provider = provider,
                                page = row.page, cellX = row.cellX, cellY = row.cellY,
                                spanX = row.spanX, spanY = row.spanY,
                            )
                        }
                    }
                    else -> {
                        // A restored widget row carries a provider but no bound id → placeholder until
                        // re-bound; anything else is a plain app. (Local val so the null-check smart-casts
                        // — widgetProvider is a cross-module property that can't be smart-cast directly.)
                        val wp = row.widgetProvider
                        if (wp != null) {
                            ComponentName.unflattenFromString(wp)?.let { provider ->
                                PendingWidget(
                                    rowId = row.id,
                                    provider = provider,
                                    page = row.page, cellX = row.cellX, cellY = row.cellY,
                                    spanX = row.spanX, spanY = row.spanY,
                                )
                            }
                        } else {
                            byKey[row.key]?.let { PlacedApp(it, row.page, row.cellX, row.cellY, row.id) }
                        }
                    }
                }
            }
        val occupied = homeItems.filter { it.containerId == HomeItemEntity.HOME }.map { it.page }.toSet()
        // A new trailing page is offered transiently by the workspace while dragging, and becomes
        // permanent once an icon lands.
        val pageCount = permanentPageCount(occupied, settings.homePageCount)
        HomeUiState(
            settings = settings,
            apps = apps,
            placedKeys = homeItems.mapNotNullTo(HashSet()) { if (it.isApp) it.key else null },
            dockEntries = dockEntries,
            entries = entries,
            pageCount = pageCount,
            homePage = settings.homePage.coerceIn(0, pageCount - 1),
            occupiedPages = occupied,
            badges = badges,
            swipeUpTargets = resolveSwipeUpTargets(swipeUpApps, byKey),
            swipeDownTargets = resolveSwipeUpTargets(swipeDownApps, byKey),
            loaded = true,
            homeProfileId = content.homeProfileId,
        )
    }.combine(homeProfiles.profiles) { home, profiles -> home.copy(profiles = profiles) }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    /** Launches [appItem], with a zoom from its icon when [from] says where it was tapped. */
    fun launch(appItem: AppItem, from: AppLaunch? = null) {
        appRepository.launch(appItem, from?.sourceBounds, from?.options).onFailure {
            Log.w("HomeViewModel", "Failed to launch ${appItem.key}", it)
        }
    }

    /** The left-edge swipe is armed only while its app still resolves: an uninstalled target left the
     *  gesture swallowing right-drags on the first page with nothing to open. */
    val leftSwipeAvailable: StateFlow<Boolean> =
        combine(settingsRepository.settings, appRepository.apps) { s, apps ->
            s.leftSwipeAppKey.isNotBlank() && apps.any { it.key == s.leftSwipeAppKey }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), false)

    /**
     * Launches the app bound to the home left-edge swipe (Settings ▸ Eleet ▸ Vasen reuna). No-op when
     * none is configured (blank key) or the app no longer resolves (e.g. uninstalled).
     */
    fun onLeftSwipe(onResolved: (AppItem) -> Unit) = viewModelScope.launch {
        val key = settingsRepository.settings.first().leftSwipeAppKey
        if (key.isBlank()) return@launch
        appRepository.apps.first().firstOrNull { it.key == key }?.let(onResolved)
    }

    /** "Not now" on the set-as-default card: hide it on this device from now on. */
    fun dismissDefaultReminder() {
        viewModelScope.launchSettingsWrite(::notify) { settingsRepository.dismissDefaultReminder() }
    }

    /** Launches a pinned deep shortcut placed on the home screen (a disabled one explains itself). */
    fun launchShortcut(shortcut: PlacedShortcut) = AppShortcuts.startById(
        context, shortcut.packageName, shortcut.shortcutId, shortcut.userSerial, shortcut.enabled, shortcut.disabledMessage,
    )

    /**
     * What the screen of the home profile [profile] asks to be ADDED to its layout. [work] is given that
     * profile's settings (its grid) and runs while the profile is on and stays on; with another profile on it does
     * not run, and null is returned. The screen hands [profile] over from the state it was drawn from: the grid
     * used to be read from the settings and the row stored in a transaction that read the profile again, so a
     * switch between the two stored the row in the other profile, at a cell counted for the first one's columns.
     */
    private suspend fun <T> onHomeOf(profile: Long, work: suspend (LauncherSettings) -> T): T? =
        homeLayoutRepository.whileProfileIsOn(profile) { work(settingsRepository.settings.first()) }

    /**
     * What the screen of the home profile [profile] asks to be CHANGED in its layout, where no grid is needed
     * ([onHomeOf] is the same with the grid). EVERY change of the layout below goes through one of the two:
     * each is asked for a profile, the one whose screen the user acted on, which the screen hands over from
     * the profile it was made for. Never the profile of this view model's state when the handler runs: that
     * can already be the next profile's while the last one's screen still takes the finger's lift. An app is
     * named by its key and the same app can be on two profiles' home screens, a cell means another thing in
     * another grid, and a row id of a profile that is not on names nothing: asked for a profile that is not
     * on, nothing is changed. The hold spans whatever the change first reads (the dock as shown, the grid).
     */
    private suspend fun <T> onLayoutOf(profile: Long, work: suspend () -> T): T? =
        homeLayoutRepository.whileProfileIsOn(profile, work)

    /** Removes a folder together with its apps — offered only for a folder that shows no apps (all
     *  of them disabled or gone), which could otherwise never leave its cell. */
    fun removeFolder(folderId: Long, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) {
            // Re-checked against the current state: its apps may have come back since the drag began.
            val state = uiState.value
            if (state.homeProfileId != profile) return@onLayoutOf
            val folder = state.entries.filterIsInstance<PlacedFolder>().firstOrNull { it.id == folderId }
                ?: state.dockEntries.filterIsInstance<DockFolder>().firstOrNull { it.rowId == folderId }?.folder
            if (folder != null && folder.children.isEmpty() && !folder.containsShortcuts) {
                homeLayoutRepository.removeFolder(folderId, keepShortcutChildren = true)
            }
        }
    }

    /** The folder card's confirmed deletion removes its rows and reconciles the affected shortcuts. */
    fun deleteFolder(folderId: Long, profile: Long) =
        viewModelScope.launch { onLayoutOf(profile) { withPinCleanup { homeLayoutRepository.removeFolder(folderId) } } }

    /** The row, the system's replacement pin set and the picked icon change under one lock:
     * a pin or restore that runs next must see all three, even if the screen closes. */
    private suspend fun <T> withPinCleanup(pruneCopies: Boolean = false, change: suspend () -> T): T = withContext(Dispatchers.IO) {
        ShortcutPinLock.withLock { commitPinRemoval(pruneCopies, change) }
    }

    private suspend fun <T> commitPinRemoval(pruneCopies: Boolean = false, change: suspend () -> T): T = withContext(NonCancellable) {
        val (result, lost) = homeLayoutRepository.trackPinRemoval(change)
        lost.map { it.packageName }.distinct().forEach(shortcutCache::invalidate)
        // The row transaction has committed. A sweep also cleans up orphans from earlier runs.
        if (pruneCopies || lost.isNotEmpty()) homeLayoutRepository.pruneShortcutCopies()
        lost.groupBy { it.packageName to it.userSerial }.forEach { (owner, removed) ->
            AppShortcuts.setPinned(context, owner.first, owner.second, removed.first().shortcutIds)
            for (pin in removed) {
                if (shortcutIconStaysAfterRemoval(pin.removedShortcutId, pin)) continue
                try {
                    customIcons.setShortcutIcon(ShortcutIconKey.of(owner.first, pin.removedShortcutId, owner.second), null, changeLabel = true)
                } catch (failure: IOException) {
                    Log.w("HomeViewModel", "Could not clear the removed shortcut's icon", failure)
                }
            }
        }
        result
    }

    fun removeShortcut(rowId: Long, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) { withPinCleanup { homeLayoutRepository.removeShortcut(rowId, HomeItemEntity.HOME) } }
    }

    fun removeFolderShortcut(rowId: Long, folderId: Long, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) { withPinCleanup { homeLayoutRepository.removeShortcut(rowId, folderId) } }
    }

    /** A dismissed editor may race a deletion or a restore. Check its exact row under both locks. */
    fun editShortcut(shortcut: PlacedShortcut, icon: CustomIcon?, name: String?, profile: Long) =
        viewModelScope.launchSettingsWrite(::notify) {
            onLayoutOf(profile) {
                ShortcutPinLock.withLock {
                    if (homeLayoutRepository.hasShortcut(shortcut.rowId, shortcut.iconKey)) {
                        customIcons.setShortcutIcon(shortcut.iconKey, icon, name, changeLabel = name != null)
                    }
                }
            }
        }

    /** Pins [item] in the system (IO — the Binder round-trips must not run on the main thread) and
     *  places it on the home grid only if the system pin succeeded (else it would be a dead cell).
     *  When home has no room for it the system pin is released again — re-pinned to the ids home
     *  shows, as [removeShortcut] does — so the system never holds a shortcut home cannot show. For the
     *  home profile [profile], the one whose screen offered the pin ([onHomeOf]). */
    fun pinShortcut(item: AppShortcuts.Item, profile: Long) = viewModelScope.launch {
        // The profile's hold first, then the pin lock: the order every holder of both keeps.
        onHomeOf(profile) { s ->
            ShortcutPinLock.withLock {
                val held = homeLayoutRepository.homeShortcutIds(item.packageName, item.userSerial)
                if (!AppShortcuts.pin(context, item, held)) return@withLock
                if (!homeLayoutRepository.addShortcut(item.packageName, item.id, item.userSerial, s.homeColumns, s.homeRows)) {
                    val remaining = homeLayoutRepository.homeShortcutIds(item.packageName, item.userSerial)
                    AppShortcuts.setPinned(context, item.packageName, item.userSerial, remaining)
                    notify(HomeNotice.HomeFull)
                }
            }
        }
    }

    /**
     * Stores a widget at [placement], the rectangle the user chose on the screen of the home profile [profile].
     * False, with nothing stored, also when that profile is not on any more: an app widget is bound and set up
     * in between, in the system's dialogs, and the profile can be switched meanwhile. The caller then frees the
     * widget id it had allocated; stored for the profile that came on, the widget would sit in a grid it was
     * never placed in.
     */
    suspend fun addWidgetAt(
        appWidgetId: Int?, provider: String?, builtinType: String?,
        placement: org.arkikeskus.launcher.model.WidgetPlacement,
        profile: Long,
    ): Boolean = onHomeOf(profile) { s ->
        val target = HomeItemEntity.profileSwitchTarget(builtinType)
        if (target != null && (s.desktopLocked || target == profile || homeProfiles.profiles.first().none { it.id == target })) {
            return@onHomeOf false
        }
        homeLayoutRepository.addWidgetAt(appWidgetId, provider, builtinType, placement, s.homeColumns, s.homeRows)
    } ?: false

    // --- Pages (the empty-area menu) -----------------------------------------------------------

    private val pageOperations = WorkspacePageOperations(
        settings = { settingsRepository.settings.first() },
        occupiedPages = {
            homeLayoutRepository.homeItems.first().filter { it.containerId == HomeItemEntity.HOME }
                .map { it.page }.toSet()
        },
        insertRows = homeLayoutRepository::insertPage,
        removeRows = { page, purge ->
            if (purge) withPinCleanup { homeLayoutRepository.removeEmptyPage(page, true) }
            else homeLayoutRepository.removeEmptyPage(page)
        },
        save = settingsRepository::setHomePages,
        inProfile = { shown, work -> homeLayoutRepository.whileProfileIsOn(shown, onReadFailure = { PAGE_FAILED }, work = work) },
    )

    /*
     * A page operation is for the home profile [profile]: the one the MENU it was chosen from showed, handed
     * over by the screen with the page. Not the one this view model's state shows when the handler runs: the
     * state can already be the next profile's while the menu on screen is still the last one's, and the
     * page of the same number in the next profile would be the one opened, removed or made the home page.
     */

    /** Opens an empty page at [at] (0..pageCount); what was there and after moves right. Returns the
     *  new index, -1 at the page limit, [PAGE_NOT_SHOWN] when [profile] is not on, or [PAGE_FAILED] when
     *  storage refused. */
    suspend fun insertPage(at: Int, profile: Long): Int =
        pageOperation { pageOperations.insert(at, profile) ?: return PAGE_NOT_SHOWN } ?: PAGE_FAILED

    /** HOME returns to [page] from now on. */
    fun setHomePage(page: Int, profile: Long) = viewModelScope.async {
        pageOperation { pageOperations.setHome(page, profile) ?: PAGE_NOT_SHOWN } ?: PAGE_FAILED
    }


    /** Removes an empty page, returning its navigation destination, null when rejected (not empty,
     *  the only page), or [PAGE_FAILED] when storage refused. */
    suspend fun removeEmptyPage(page: Int, profile: Long): Int? =
        pageOperation {
            // "This page shows nothing, delete what is left on it" is judged from this state, so the state
            // must be [profile]'s, and the removal is held to that profile: asked a moment after a switch, it
            // reached the NEW profile's page.
            val state = uiState.value
            if (state.homeProfileId != profile || !homeLayoutRepository.isProfileOn(profile)) return PAGE_NOT_SHOWN
            pageOperations.remove(page, purge = state.entries.none { it.page == page }, profile = profile) ?: return null
        } ?: PAGE_FAILED

    private suspend inline fun pageOperation(block: () -> Int): Int? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("HomeViewModel", "page operation failed", e)
        null
    }

    /**
     * Removes a placed widget row of the home profile [profile], then calls [removed], where the caller frees
     * the widget's host id. Only then: asked after a switch the row is not removed (it is the other profile's
     * and stays on its home screen), and an id freed all the same left that row bound to a widget that was gone.
     */
    fun removeWidget(rowId: Long, profile: Long, removed: () -> Unit = {}) = viewModelScope.launch {
        if (onLayoutOf(profile) { homeLayoutRepository.removeWidget(rowId) } != null) removed()
    }

    /** Turns bound widget rows whose id this device's host never allocated back into placeholders
     *  (the Google Auto Backup / device-transfer restore path — see HomeScreen's startup sweep). */
    suspend fun unbindStaleWidgets(validIds: Set<Int>) = homeLayoutRepository.unbindStaleWidgets(validIds)

    /** Binds a restored placeholder widget of the home profile [profile] to its freshly allocated
     *  [appWidgetId] (the caller did the allocate + system bind/configure); the row turns back into a live
     *  widget. False, with nothing bound, also when that profile is not on any more ([addWidgetAt]). */
    suspend fun bindRestoredWidget(rowId: Long, appWidgetId: Int, profile: Long): Boolean =
        onLayoutOf(profile) { homeLayoutRepository.bindRestoredWidget(rowId, appWidgetId) } ?: false

    /** Device-local ids of all bound widgets (for the startup AppWidgetHost id reconcile). */
    suspend fun boundWidgetIds(): Set<Int> = homeLayoutRepository.boundWidgetIds()

    /** The dock's shown slots in their new order; rows the column cap hides keep their place after them. */
    fun reorderDock(newOrder: List<DockEntry>, profile: Long) =
        viewModelScope.launch { onLayoutOf(profile) { homeLayoutRepository.reorderDock(newOrder.map { it.rowId }) } }

    /**
     * Takes [appItem]'s own icon off the home screen of the home profile [profile], the one the screen showed
     * when the user asked (the menu's "Remove", an icon dragged to the remove area). An app is named by its
     * key, and the same app can be on another profile's home screen: the removal runs only while [profile] is
     * on and stays on, so a switch right after the tap does not take the icon from the other profile.
     */
    fun removeFromHome(appItem: AppItem, profile: Long) =
        viewModelScope.launch { homeLayoutRepository.whileProfileIsOn(profile) { homeLayoutRepository.removeFromHome(appItem) } }

    /** A drawer icon dropped between dock tiles at [index] (counted over the shown slots). */
    fun addToDockAt(appItem: AppItem, index: Int, shownIds: List<Long> = uiState.value.drawnDockIds, profile: Long) =
        viewModelScope.launch { onLayoutOf(profile) { homeLayoutRepository.addToDockAt(appItem, index, shownIds) } }

    /** As [removeFromHome], for [appItem]'s own tile in the dock of the home profile [profile]. */
    fun removeFromDock(appItem: AppItem, profile: Long) =
        viewModelScope.launch { homeLayoutRepository.whileProfileIsOn(profile) { homeLayoutRepository.removeFromDock(appItem) } }

    /** The home_items container the dragged app's row is in, for a drop onto a dock app or folder:
     *  null for the drawer (no row). [openFolderId] is the folder whose card the drag left, if any. */
    fun dockDropContainer(source: DragSource, openFolderId: Long?): Long? = when (source) {
        DragSource.Home -> HomeItemEntity.HOME
        DragSource.Dock -> HomeItemEntity.DOCK
        DragSource.Folder -> openFolderId
        DragSource.Drawer -> null
    }

    /** A home folder dropped between dock tiles at [index]. */
    fun moveFolderToDock(folderId: Long, index: Int, shownIds: List<Long> = uiState.value.drawnDockIds, profile: Long) = viewModelScope.launch {
        withContext(NonCancellable) {
            onLayoutOf(profile) { homeLayoutRepository.moveFolderToDock(folderId, index, shownIds) }
        }
    }

    /** A dock folder dropped on a home cell; false (nothing changed) unless the cell is free. */
    suspend fun moveDockFolderToHome(folderId: Long, page: Int, cellX: Int, cellY: Int, profile: Long): Boolean =
        onLayoutOf(profile) { homeLayoutRepository.moveDockFolderToHome(folderId, page, cellX, cellY) } ?: false

    /** Puts [appItem] at the first free cell of the home profile [profile] ([onHomeOf]). */
    fun addToHome(appItem: AppItem, profile: Long) = viewModelScope.launch {
        val added = onHomeOf(profile) { s -> homeLayoutRepository.addToHome(appItem, s.homeColumns, s.homeRows) }
        if (added == false) notify(HomeNotice.HomeFull)
    }

    /**
     * Runs [work] with its layout calls going to the home profile [original], when there is such a profile:
     * handed that profile's grid, and nothing run when the profile is not there. The look and the work are one
     * step under the hold a deletion of a profile takes ([HomeLayoutRepository.whileProfileStays]), so the
     * rows [work] writes are a listed profile's. Nothing slow belongs in [work]: a switch, a page operation
     * and a pin request wait for it.
     */
    private suspend fun inTheOriginalHome(original: Long, work: suspend (grid: HomeProfileGrid) -> Unit) {
        homeLayoutRepository.whileProfileStays {
            val grid = settingsRepository.gridOfHomeProfile(original) ?: return@whileProfileStays
            homeLayoutRepository.inProfile(original) { work(grid) }
        }
    }

    /** Queues a notice for the screen; the buffer absorbs a burst while nothing collects yet. */
    private fun notify(notice: HomeNotice) {
        _notices.trySend(notice)
    }

    /** Moves/swaps a home shortcut; returns whether the repository accepted it (see [Workspace]). */
    suspend fun moveItem(appItem: AppItem, page: Int, cellX: Int, cellY: Int, profile: Long): Boolean =
        onLayoutOf(profile) { homeLayoutRepository.moveItem(appItem, page, cellX, cellY) } ?: false

    /** Moves/swaps a folder to a home cell (folder relocation on the grid). */
    suspend fun moveFolder(folderId: Long, page: Int, cellX: Int, cellY: Int, profile: Long): Boolean =
        onLayoutOf(profile) { homeLayoutRepository.moveFolder(folderId, page, cellX, cellY) } ?: false

    /** Moves or resizes a widget to the given bounds; returns whether the repository accepted it
     *  (the Workspace clears its optimistic override on false). */
    suspend fun setWidgetBounds(rowId: Long, page: Int, cellX: Int, cellY: Int, spanX: Int, spanY: Int, profile: Long): Boolean =
        onHomeOf(profile) { s ->
            homeLayoutRepository.setWidgetBounds(rowId, page, cellX, cellY, spanX, spanY, s.homeColumns, s.homeRows)
        } ?: false

    fun moveToHome(appItem: AppItem, page: Int, cellX: Int, cellY: Int, folderName: String, profile: Long) =
        moveToHome(appItem, page, cellX, cellY, folderName, null, profile)

    /** Cross-surface: an icon dragged from the dock onto a home cell — place it (an app there makes
     *  a folder named [folderName], a folder there takes it in) and leave the dock. One transaction;
     *  NonCancellable so a ViewModel clear mid-way can't strand the item on both surfaces. Both surfaces
     *  are the home profile [profile]'s, from the grid's reading to the last row written: with a switch in
     *  between, the icon of the same app left the OTHER profile's dock for its home screen. */
    fun moveToHome(appItem: AppItem, page: Int, cellX: Int, cellY: Int, folderName: String, shownShortcutId: Long?, profile: Long) = viewModelScope.launch {
        withContext(NonCancellable) {
            val result = onHomeOf(profile) { s ->
                homeLayoutRepository.moveDockAppToHome(appItem, page, cellX, cellY, s.homeColumns, s.homeRows, folderName, shownShortcutId)
            }
            // Placed, blocked (the icon snaps back to the dock) and not asked of this profile need no word.
            if (result == PlaceResult.HomeFull) notify(HomeNotice.HomeFull)
        }
    }

    /** Cross-surface: a home icon dragged into the dock at [index] — its row moves to the dock. The profile is
     *  held from the reading of the dock as shown to the write ([moveToHome]): read first and held after, a
     *  switch between the two moved the same app's icon in the other profile, or made it a new dock icon. */
    fun moveToDock(appItem: AppItem, index: Int, shownIds: List<Long> = uiState.value.drawnDockIds, profile: Long) = viewModelScope.launch {
        withContext(NonCancellable) {
            // [index] counts the dock as shown; rows that don't resolve are skipped in it.
            onLayoutOf(profile) { homeLayoutRepository.moveHomeAppToDock(appItem, index, shownIds) }
        }
    }

    /** Drop an app onto another home app → make a folder of the two. */
    fun createFolder(target: AppItem, dropped: AppItem, name: String, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) { homeLayoutRepository.createFolder(target, dropped, name) }
    }

    /** Drop an app onto an existing folder → add it to that folder. */
    fun addToFolder(appItem: AppItem, folderId: Long, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) { homeLayoutRepository.addToFolder(appItem, folderId) }
    }

    /** Take an app out of a folder back onto the home screen (dissolves the folder if one is left). */
    fun removeFromFolder(appItem: AppItem, folderId: Long, profile: Long) = viewModelScope.launch {
        val stayed = onHomeOf(profile) { s -> !homeLayoutRepository.removeFromFolder(appItem, folderId, s.homeColumns, s.homeRows) }
        if (stayed == true) notify(HomeNotice.HomeFull)
    }

    /** The editor's "Add apps" list, confirmed (discussion #16): the ticked apps join the folder, in the
     *  order they were ticked. */
    fun addAppsToFolder(folderId: Long, apps: List<AppItem>, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) { homeLayoutRepository.addAppsToFolder(folderId, apps) }
    }

    /** The editor's "Sort A-Z" (discussion #16): the folder's children in the order of their names, capitals
     *  aside, as the app drawer lists apps. Done once: an app added later goes to the end again. */
    fun sortFolderByName(folderId: Long, profile: Long) = viewModelScope.launch {
        if (!homeLayoutRepository.isProfileOn(profile)) return@launch
        val state = uiState.first { it.loaded }
        onLayoutOf(profile) {
            if (state.homeProfileId != profile) return@onLayoutOf
            val folder = state.entries.filterIsInstance<PlacedFolder>().find { it.id == folderId }
                ?: state.dockEntries.filterIsInstance<DockFolder>().find { it.rowId == folderId }?.folder
                ?: return@onLayoutOf
            homeLayoutRepository.sortFolderRows(folderId, folder.children.sortedBy { it.label.lowercase() }.map { it.rowId })
        }
    }

    fun moveShortcutToDock(rowId: Long, from: Long, index: Int, shown: List<Long>, profile: Long) =
        viewModelScope.async { onLayoutOf(profile) { homeLayoutRepository.moveShortcutToDock(rowId, from, index, shown) } ?: false }

    fun moveDockShortcutToHome(rowId: Long, page: Int, x: Int, y: Int, target: Long?, name: String, profile: Long) =
        viewModelScope.launch { onLayoutOf(profile) { homeLayoutRepository.moveDockShortcutToHome(rowId, page, x, y, target, name) } }

    fun dropAppOnDockTile(app: AppItem, from: Long?, targetId: Long, name: String, profile: Long) =
        viewModelScope.launch { onLayoutOf(profile) { homeLayoutRepository.dropAppOnDockTile(app, from, targetId, name) } }

    fun dropOnTile(rowId: Long, from: Long, targetId: Long, container: Long, name: String, profile: Long) =
        viewModelScope.async { onLayoutOf(profile) { homeLayoutRepository.dropOnTile(rowId, from, targetId, container, name) } ?: false }

    fun removeFromFolder(rowId: Long, folderId: Long, profile: Long) = viewModelScope.launch {
        val result = onHomeOf(profile) { s -> homeLayoutRepository.takeFromFolder(rowId, folderId, s.homeColumns, s.homeRows) }
        if (result == PlaceResult.HomeFull) notify(HomeNotice.HomeFull)
    }

    fun reorderInFolder(folderId: Long, rowId: Long, beforeId: Long?, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) { homeLayoutRepository.moveWithinFolder(folderId, rowId, beforeId) }
    }

    fun moveOutOfFolder(rowId: Long, folderId: Long, page: Int, x: Int, y: Int, name: String, profile: Long) =
        viewModelScope.launch {
            withContext(NonCancellable) {
                val result = onHomeOf(profile) { s ->
                    homeLayoutRepository.moveOutOfFolderTo(rowId, folderId, page, x, y, s.homeColumns, s.homeRows, name, allowTileDrop = false)
                }
                if (result == PlaceResult.HomeFull) notify(HomeNotice.HomeFull)
            }
        }

    /** A drag inside the open folder ended at a new slot: [appItem] goes just before [before]
     *  (null = last). */
    fun reorderInFolder(folderId: Long, appItem: AppItem, before: AppItem?, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) { homeLayoutRepository.moveWithinFolder(folderId, appItem, before) }
    }

    /** Cross-surface: an app dragged out of its open folder onto a home cell — placed with the same
     *  rules as a drawer drop (an app there makes a folder named [folderName], a folder there takes
     *  it in); a full home reports [HomeNotice.HomeFull] and leaves the app in the folder. */
    fun moveOutOfFolder(
        appItem: AppItem, folderId: Long, page: Int, cellX: Int, cellY: Int, folderName: String, profile: Long,
    ) = viewModelScope.launch {
        withContext(NonCancellable) {
            val result = onHomeOf(profile) { s ->
                homeLayoutRepository.moveOutOfFolderTo(appItem, folderId, page, cellX, cellY, s.homeColumns, s.homeRows, folderName)
            }
            if (result == PlaceResult.HomeFull) notify(HomeNotice.HomeFull)
        }
    }

    /** Cross-surface: an app dragged out of its open folder into the dock at [index] (null = after
     *  the last slot) — its child row becomes a dock row (one transaction; NonCancellable so a
     *  ViewModel clear can't strand it). */
    fun moveFolderAppToDock(appItem: AppItem, folderId: Long, index: Int? = null, shownIds: List<Long> = uiState.value.drawnDockIds, profile: Long) = viewModelScope.launch {
        withContext(NonCancellable) {
            onLayoutOf(profile) { homeLayoutRepository.moveChildToDock(appItem, folderId, index, shownIds) }
        }
    }

    fun moveFolderAppToDock(rowId: Long, folderId: Long, index: Int, shownIds: List<Long> = uiState.value.drawnDockIds, profile: Long) = viewModelScope.launch {
        withContext(NonCancellable) {
            onLayoutOf(profile) { homeLayoutRepository.moveChildToDock(rowId, folderId, index, shownIds) }
        }
    }

    /** An app dragged out of its open folder onto the remove pill leaves the home screen entirely. */
    fun removeFromFolderEntirely(rowId: Long, folderId: Long, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) { homeLayoutRepository.removeChild(rowId, folderId) }
    }

    fun removeFromFolderEntirely(appItem: AppItem, folderId: Long, profile: Long) = viewModelScope.launch {
        onLayoutOf(profile) { homeLayoutRepository.removeChild(appItem, folderId) }
    }

    fun renameFolder(folderId: Long, name: String, profile: Long) =
        viewModelScope.launch { onLayoutOf(profile) { homeLayoutRepository.renameFolder(folderId, name) } }

    /** The icon picked for a home folder of the home profile [profile] (null = back to its preview). A
     *  folder's icon is one of its profile's own values, filed by the folder's row: stored with another
     *  profile on, it would be kept among that one's values, for a folder it does not have. */
    fun setFolderIcon(folderId: Long, icon: CustomIcon?, profile: Long) =
        viewModelScope.launchSettingsWrite(::notify) { onLayoutOf(profile) { customIcons.setFolderIcon(FolderIconKey.home(folderId), icon) } }

    fun setDesktopLocked(locked: Boolean, profile: Long) = viewModelScope.launchSettingsWrite(::notify) {
        writingForHomeProfile(profile) { settingsRepository.setDesktopLocked(locked) }
    }

    /** "Edit" saved for [app]: its name (null = left as it was) and its icon (null = the app's own). */
    fun editApp(app: AppItem, name: String?, icon: CustomIcon?) = viewModelScope.launchSettingsWrite(::notify) {
        customIcons.setAppIcon(app.key, icon, label = name)
    }

    /** Every launchable app, for the "Swipe up opens" picker in Edit. */
    val allApps: StateFlow<List<AppItem>> =
        appRepository.apps.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    /** "Swipe up opens" for [app]'s icon: [target], or null for the usual swipe again. */
    fun setSwipeUpApp(app: AppItem, target: AppItem?) =
        viewModelScope.launchSettingsWrite(::notify) { settingsRepository.setSwipeUpApp(app.key, target?.key) }

    /** "Swipe down opens" for [app]'s icon: [target], or null for the usual swipe again. */
    fun setSwipeDownApp(app: AppItem, target: AppItem?) =
        viewModelScope.launchSettingsWrite(::notify) { settingsRepository.setSwipeDownApp(app.key, target?.key) }

    /** "Reset to default" in Edit: the app's own name and icon again. */
    fun resetApp(app: AppItem) = editApp(app, name = "", icon = null)

    /** Sets a custom display name for an app (blank/null clears it back to the system label). */
    fun setCustomLabel(key: String, label: String?) =
        viewModelScope.launchSettingsWrite(::notify) { settingsRepository.setCustomLabel(key, label) }
}
