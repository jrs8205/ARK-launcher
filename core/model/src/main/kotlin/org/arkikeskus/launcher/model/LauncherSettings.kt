package org.arkikeskus.launcher.model

/** User-configurable launcher settings (persisted in DataStore). */
data class LauncherSettings(
    val dockEnabled: Boolean = true,
    val dockColumns: Int = 4,
    val homeColumns: Int = 4,
    /** Home-grid row count — more rows = tighter icon rows + more free cells for widgets. */
    val homeRows: Int = 6,
    val drawerColumns: Int = 4,
    val showDrawerSearch: Boolean = true,
    val swipeUpForDrawer: Boolean = true,
    val swipeDownForNotifications: Boolean = true,
    /** Issue #17 (opt-in, Nova-style): a swipe up that starts on a HOME folder icon opens the folder's first app
     *  (in the folder's own order) instead of the drawer. Off, the swipe drives the drawer as from anywhere on
     *  home. Home only: dock folders and the drawer keep their gestures. */
    val folderSwipeOpensFirstApp: Boolean = false,
    val showDockLabels: Boolean = false,
    val showHomeLabels: Boolean = true,
    val showDrawerLabels: Boolean = true,
    /** The name under a home folder's tile (issue #17); off keeps the tile alone. Labels off hide it too. */
    val showHomeFolderNames: Boolean = true,
    /** The name under an app-drawer folder's tile; off keeps the tile alone. Labels off hide it too. */
    val showDrawerFolderNames: Boolean = true,
    val dockBackgroundOpacity: Float = DEFAULT_DOCK_BACKGROUND,
    /** Extra room under the dock in dp (issue #24), on top of the navigation-bar inset, so the thumb reaches it
     *  on a tall phone; 0 keeps the dock where it has always been, at most [MAX_DOCK_BOTTOM_SPACING]. */
    val dockBottomSpacing: Int = 0,
    /** Opacity of the app drawer's background (0 = the wallpaper shows through, 1 = solid); issue #21. */
    val drawerBackgroundOpacity: Float = DEFAULT_DRAWER_BACKGROUND,
    /** ARGB colour of the app drawer's background, null for the theme's own surface (a Telegram request after 0.9.9),
     *  or [DRAWER_COLOR_TRANSPARENT] for no colour layer at all. The drawer's text takes black or white by what it
     *  really looks like ([drawerSurface]). Off, and locked in Settings, while the user's own picture is set. */
    val drawerBackgroundColor: Int? = null,
    /** How much the user's own picture behind the drawer is darkened for legibility (0 = the picture as it is, 1 =
     *  black), in place of the colour and its opacity while the picture is set; the owner's 1.0.0 notes. */
    val drawerPictureDim: Float = DEFAULT_DRAWER_PICTURE_DIM,
    val showPageIndicator: Boolean = true,
    /** How the page dots mark the home page: a ring around its dot ([MARKER_RING]) or a house glyph
     *  in place of the dot ([MARKER_HOUSE]). */
    val homePageMarker: String = MARKER_RING,
    /** How fast the home pager settles on a page (its snap and every programmatic page change):
     *  [SPEED_NORMAL], [SPEED_FAST] or [SPEED_FASTEST] (issue #18). */
    val pageSwitchSpeed: String = SPEED_NORMAL,
    /** The launcher's font for every text it draws itself (home labels, the clock, the drawer, Settings):
     *  one of [FONTS], device families Android ships (a Telegram request after 0.9.9). Widgets draw
     *  their own text and keep their own fonts. */
    val fontFamily: String = FONT_DEFAULT,
    /** The colour the whole launcher is coloured from (Settings > Appearance): one of [BASE_COLOURS].
     *  Eight hues, [BASE_COLOUR_BLACK] for a look without colour, [BASE_COLOUR_CLASSIC] for the greys and
     *  the orange of the look before 1.1.0, and [BASE_COLOUR_CHAMELEON], which follows the wallpaper. */
    val baseColour: String = BASE_COLOUR_DEFAULT,
    /** The wallpaper colour (ARGB) the Chameleon last followed, so the first frame after a start is
     *  already in it; null before the first one. This phone's own: never in a backup. */
    val chameleonLastArgb: Int? = null,
    /** Swiping past the last home page continues to the first one, and back from the first to the
     *  last (unless the left-edge app takes that swipe). Off keeps the bounce back from the end. */
    val infiniteScroll: Boolean = true,
    /** The system wallpaper moves with the home pages (Settings > Home). Off leaves it where the
     *  system puts it. */
    val wallpaperScroll: Boolean = true,
    /** The charging animation: a glow on the home screen when the charger is connected, and the battery
     *  glyph of the launcher's own status bar filling while it charges. */
    val chargingAnimation: Boolean = true,
    /** The entry to the private space does not show while the space is locked. The launcher's own switch,
     *  used where Android's setting of the same name cannot be read (Android 15). */
    val hidePrivateSpaceWhenLocked: Boolean = false,
    /** "Not now" on the set-as-default card: it stays hidden on this device (Settings still offers
     *  the default-launcher row). Device-local, never in a backup. */
    val defaultReminderDismissed: Boolean = false,
    val showNotificationDots: Boolean = true,
    /** When notification dots are on: true shows the count (Nova-style), false shows a plain dot. */
    val notificationDotCount: Boolean = true,
    /** Size multiplier for the notification dot/badge (1.0 = default). */
    val notificationDotScale: Float = 1.0f,
    /** Render app icons as Material You themed (monochrome) icons where the app provides one. */
    val useThemedIcons: Boolean = false,
    /** Package name of the selected third-party icon pack (empty = system default). Overrides
     *  [useThemedIcons] when set: mapped apps use the pack's icon, unmapped apps are masked to its style. */
    val iconPackPackage: String = "",
    /** The shape every app icon is cut to (issue #26); the system's leaves the icons as the phone shapes them. */
    val iconShape: IconShape = IconShape.SYSTEM,
    /** Include contacts in app-drawer search (gated by READ_CONTACTS; requested when enabled). */
    val searchContacts: Boolean = false,
    /** The app-drawer search also finds the apps the user has hidden (discussion #34). Off unless asked for:
     *  an app is often hidden so that it is not come across. Hidden apps stay out of the lists either way. */
    val searchHiddenApps: Boolean = false,
    /** App key launched by the left-edge home swipe (Settings ▸ Eleet); blank = gesture disabled. */
    val leftSwipeAppKey: String = "",
    /** App key opened by a tap on the smartspace weather line (Settings > Home); blank = plain text. */
    val weatherAppKey: String = "",
    /** Lock the desktop layout: when true, home + dock items can't be moved, removed, or added. */
    val desktopLocked: Boolean = false,
    /** Apps card on/off, including newly installed apps. Older backups only have this flag. */
    val showFrequentApps: Boolean = false,
    val drawerKeyboard: Boolean = false,
    val newestApps: Boolean = false,
    val twoAppRows: Boolean = false,
    /** Reopen the app drawer scrolled back to the top (Pixel-style) rather than remembering the last
     *  scroll position — keeps the "most used" row and A–Z start visible on every open. */
    val drawerOpensAtTop: Boolean = true,
    /** The drawer's search field at the bottom, in reach of the thumb, with the "most used" card right
     *  above it (issue #33); at the top, as it always was, when false. */
    val drawerSearchAtBottom: Boolean = false,
    /** "Most used" also counts apps opened elsewhere than in the launcher (a notification, a widget,
     *  another app), read from Android's usage access when the user has given it (issue #33). Off by default. */
    val countSystemUsage: Boolean = false,
    /** List the app drawer's folders A–Z (case aside) instead of in the user's own order. */
    val sortDrawerFolders: Boolean = false,
    /** Seat the app drawer's folders among the apps by name (issue #22) instead of leading the grid. */
    val mixDrawerFolders: Boolean = false,
    /** Icons per row in an open folder, on the home screen and in the app drawer (a Telegram request). */
    val folderColumns: Int = 4,
    /** The settings sections folded under their titles, by id (a Telegram request); empty = all open. */
    val collapsedSettingsSections: Set<String> = emptySet(),
    /** Blur the wallpaper behind the window as the app drawer rises (a Telegram request, Android 12+). */
    val blurBehindDrawer: Boolean = false,
    /** Multiplier on the drawer blur's radius (1.0 = the 0.9.9 blur, 0.1–2.0; a Telegram request). */
    val drawerBlurStrength: Float = 1.0f,
    /** With themed icons on, apps without a monochrome layer get a silhouette of their icon (a Telegram request). */
    val themeAllIcons: Boolean = false,
    /** Apps placed on the home screen (its pages, its folders, the dock) leave the drawer's list; the search
     *  still finds them (a Telegram request after 0.9.7, opt-in). */
    val hideHomeAppsFromDrawer: Boolean = false,
    /** Size multiplier for app icon labels across home/dock/drawer/folders (1.0 = the default 11sp). */
    val appLabelTextScale: Float = 1.0f,
    /** Size multiplier for app icons across home/dock/drawer/folders (1.0 = each surface's nominal size;
     *  the cell still caps the result). */
    val iconScale: Float = 1.0f,
    /** Size multiplier for the app drawer's icons (its tiles and folder cards), apart from [iconScale] which
     *  sizes home, the dock and home folders. Unset it follows [iconScale], so the single slider of versions
     *  before 0.9.8 keeps looking the same (a Telegram request). */
    val drawerIconScale: Float = 1.0f,
    /** Multiplier on the system long-press timeout before an icon's menu opens or it can be moved
     *  (1.0 = the system's own delay, 0.5–2.0). */
    val longPressScale: Float = 1.0f,
    /** Multiplier on the travel a swipe that starts on an icon with a swipe action of its own (an app's
     *  "Swipe up/down opens" choice, a folder's first app) needs before the action fires (1.0 = the
     *  usual touch slop, up to 4.0). The drawer and the shade keep the usual slop elsewhere. */
    val iconSwipeDistance: Float = 1.0f,
    /** Let home-screen labels (apps, folders, shortcuts) wrap onto a second line. Off keeps the
     *  single line the home grid has always had; the dock stays single-line either way. */
    val twoLineHomeLabels: Boolean = false,
    /** Let app-drawer labels (apps, folders, the "most used" row) wrap onto a second line — the
     *  drawer's long-standing look, so this defaults on. */
    val twoLineDrawerLabels: Boolean = true,
    /** Missing in older profiles: their fixed swatch (including untouched white) remains in use. */
    val automaticHomeLabels: Boolean = false,
    /** This device's most recent system wallpaper colours, available before the first frame. */
    val lastHomeWallpaper: WallpaperLook = WallpaperLook(),
    /** The profile's fixed swatch, also remembered while Automatic is selected. */
    val appLabelColor: Int = 0xFFFFFFFF.toInt(),
    /** ARGB colour for the app drawer's grid labels (apps and folders), or null for the automatic black or white
     *  the drawer picks by what it looks like (see [drawerBackgroundColor]); the owner's 1.0.1 ask, the choice
     *  home's labels have. */
    val drawerLabelColor: Int? = null,
    /** Show a slim status bar (clock + battery + signal, with dynamic battery/signal colors) at the top
     *  of the home screen. */
    val showStatusBar: Boolean = false,
    /** Show the current weather (Open-Meteo; needs a location permission) in the smartspace widget. */
    val showWeather: Boolean = true,
    /** Name the weather's place with BigDataCloud's reverse geocoder when the device's own Geocoder
     *  can't. Opt-in: BigDataCloud is a proprietary service (F-Droid's NonFreeNet anti-feature). */
    val networkPlaceNames: Boolean = false,
    /** Hide the system status bar while the launcher is in the foreground (immersive/fullscreen home).
     *  Independent of [showStatusBar]; combine the two to replace the system bar with the themed one. */
    val hideSystemStatusBar: Boolean = false,
    /** Hide the system navigation bar (the gesture pill or the three buttons) while the launcher is in
     *  the foreground, home and app drawer alike. A swipe from the bottom edge still brings it back
     *  for a moment; independent of [hideSystemStatusBar]. */
    val hideSystemNavigationBar: Boolean = false,
    /** The open folder's look ([folderStyle]): app names under the icons, */
    val folderShowLabels: Boolean = true,
    /** the icons' size on top of [iconScale] (0.7-1.3), */
    val folderIconScale: Float = 1.0f,
    /** the room between the rows (0.5 = tight, 1.5 = airy), */
    val folderSpacing: Float = 1.0f,
    /** the card's ARGB colour (null = the theme's surface) */
    val folderBackgroundColor: Int? = null,
    /** and how solid the card is (1 = solid). */
    val folderBackgroundOpacity: Float = 1.0f,
    /** The clock/weather widget's card: its ARGB colour (null = the dark veil, or the theme's surface with
     *  [widgetTonalBackground]) */
    val smartspaceBackgroundColor: Int? = null,
    /** at this opacity (the veil's own out of the box), */
    val smartspaceBackgroundOpacity: Float = DEFAULT_SMARTSPACE_BACKGROUND,
    /** the multiplier on its text sizes (0.8-1.4) */
    val smartspaceTextScale: Float = 1.0f,
    /** how its weather icon is shown: [WEATHER_ICON_EMOJI], [WEATHER_ICON_COLOR] or [WEATHER_ICON_ANIMATED], */
    val weatherIconStyle: String = WEATHER_ICON_EMOJI,
    /** and that icon's size, a choice of its own for every style: one of [WEATHER_SIZES]. */
    val weatherIconSize: String = WEATHER_SIZE_STANDARD,
    /** A frosted glass panel behind the home grid, between the wallpaper and the icons, */
    val homeGlassPanel: Boolean = false,
    /** and how strong its tint is. */
    val homeGlassOpacity: Float = DEFAULT_GLASS_OPACITY,
    /** Darkness of the scrim drawn behind the themed status bar (0 = none, 1 = solid black); keeps the
     *  clock/indicators legible over bright wallpapers. Own setting, like [dockBackgroundOpacity]. */
    val statusBarScrimOpacity: Float = DEFAULT_STATUS_BAR_SCRIM,
    /** Count indicator of the built-in notifications widget: [COUNT_NUMBER], [COUNT_DOT] or [COUNT_NONE]. */
    /** Use theme surfaces for built-in widgets; false keeps the translucent wallpaper style. */
    val widgetTonalBackground: Boolean = false,
    /** Widgets keep the same side margin inside their cells as an app icon has inside its cell, instead of
     *  filling the span edge to edge (a Telegram request after 0.9.7, opt-in; Launcher3's widget padding). */
    val widgetEdgesAlignWithIcons: Boolean = false,
    val notificationWidgetCountStyle: String = COUNT_NUMBER,
    /** Double-tap on empty home-screen space locks the screen (needs the lock accessibility service). */
    val doubleTapToLock: Boolean = false,
    /** Play [lockSoundUri] when the phone locks and [unlockSoundUri] when it unlocks. */
    val lockSoundsEnabled: Boolean = false,
    /** The sound picked for locking (a content URI; "" = none). Kept on this phone only. */
    val lockSoundUri: String = "",
    /** The sound picked for unlocking (a content URI; "" = none). Kept on this phone only. */
    val unlockSoundUri: String = "",
    /** What the built-in people widget shows of a notification on the (shared) home screen:
     *  [PRIVACY_ALL] = sender + message text, [PRIVACY_SENDER] = sender only, [PRIVACY_COUNT] = the
     *  tile colors and counts but shows no text at all (pinned people keep their user-chosen name). */
    val peoplePrivacy: String = PRIVACY_ALL,
    /** Hold messages from people who aren't pinned and deliver them in batches at [peopleBatchTimes]
     *  in launcher surfaces only. Android notifications remain active so new messages from pinned
     *  people and one-time codes can bypass the batch. Missed calls always come through. */
    val peopleBatchEnabled: Boolean = false,
    /** Comma-separated "HH:mm" delivery times for the batch; see BatchSchedule. */
    val peopleBatchTimes: String = DEFAULT_BATCH_TIMES,
    /** Also show notifications that aren't from a person in the people widget, grouped by app. */
    val peopleShowApps: Boolean = true,
    /** The page the launcher opens on and the HOME button returns to (0 = the leftmost). */
    val homePage: Int = 0,
    /** Pages the user added explicitly (0 = none): the home keeps at least this many pages even
     *  when some are empty. Pages that hold an icon or widget exist regardless. */
    val homePageCount: Int = 0,
    /** The home profile these settings are of: the one that is on (`HomeProfile.id`). */
    val homeProfileId: Long = HomeProfile.FIRST_ID,
    val drawerOpenHaptic: Boolean = false,
    val centerHomeFolders: Boolean = false,
    val clockShowDate: Boolean = true,
    val clockShowAlarm: Boolean = true,
    val clockShowEvents: Boolean = true,
    val clockDateFormat: ClockDateFormat = ClockDateFormat.AUTOMATIC,
    val folderLabelColor: Int? = null,
    val drawerFolderColor: Int? = null,
    val drawerFolderOpacity: Int = 100,
    val drawerFolderLabelColor: Int? = null,
    val dockTopSpace: Int = DEFAULT_DOCK_TOP_SPACE,
    val dockSideSpace: Int = DEFAULT_DOCK_SIDE_SPACE,
    val dockDrawerButton: DockDrawerButton = DockDrawerButton.OFF,
) {
    companion object {
        const val COUNT_NUMBER = "number"
        const val COUNT_DOT = "dot"
        const val COUNT_NONE = "none"

        const val MARKER_RING = "ring"
        const val MARKER_HOUSE = "house"

        const val SPEED_NORMAL = "normal"
        const val SPEED_FAST = "fast"
        const val SPEED_FASTEST = "fastest"

        /** [fontFamily] choices: the system's default sans, its condensed sans, serif, monospace, the
         *  casual hand-drawn face and the cursive one -- all shipped with Android, nothing bundled. */
        const val FONT_DEFAULT = "default"
        const val FONT_CONDENSED = "condensed"
        const val FONT_SERIF = "serif"
        const val FONT_MONOSPACE = "monospace"
        const val FONT_CASUAL = "casual"
        const val FONT_CURSIVE = "cursive"
        val FONTS = listOf(FONT_DEFAULT, FONT_CONDENSED, FONT_SERIF, FONT_MONOSPACE, FONT_CASUAL, FONT_CURSIVE)

        /** [baseColour] choices, in the order the Appearance page shows them. */
        const val BASE_COLOUR_ORANGE = "orange"
        const val BASE_COLOUR_BLUE = "blue"
        const val BASE_COLOUR_GREEN = "green"
        const val BASE_COLOUR_VIOLET = "violet"
        const val BASE_COLOUR_ROSE = "rose"
        const val BASE_COLOUR_TEAL = "teal"
        const val BASE_COLOUR_YELLOW = "yellow"
        const val BASE_COLOUR_RED = "red"
        const val BASE_COLOUR_BLACK = "black"
        const val BASE_COLOUR_CLASSIC = "classic"
        const val BASE_COLOUR_CHAMELEON = "chameleon"
        const val BASE_COLOUR_DEFAULT = BASE_COLOUR_ORANGE
        val BASE_COLOURS = listOf(
            BASE_COLOUR_ORANGE, BASE_COLOUR_BLUE, BASE_COLOUR_GREEN, BASE_COLOUR_VIOLET, BASE_COLOUR_ROSE,
            BASE_COLOUR_TEAL, BASE_COLOUR_YELLOW, BASE_COLOUR_RED, BASE_COLOUR_BLACK, BASE_COLOUR_CLASSIC,
            BASE_COLOUR_CHAMELEON,
        )

        const val PRIVACY_ALL = "all"
        const val PRIVACY_SENDER = "sender"
        const val PRIVACY_COUNT = "count"

        const val DEFAULT_BATCH_TIMES = "08:00,12:00,17:00"

        /** [statusBarScrimOpacity] out of the box: 60 % black keeps white status text readable even
         *  over a white wallpaper, without the band looking heavy. */
        const val DEFAULT_STATUS_BAR_SCRIM = 0.6f

        /** [dockBackgroundOpacity] out of the box: a light tint that sets the dock off the wallpaper. */
        const val DEFAULT_DOCK_BACKGROUND = 0.35f

        /** The most [dockBottomSpacing] allows, in dp. */
        const val MAX_DOCK_BOTTOM_SPACING = 48
        const val DEFAULT_DOCK_TOP_SPACE = 26
        const val DEFAULT_DOCK_SIDE_SPACE = 14
        const val MAX_DOCK_SPACE = 48

        fun drawerFolderPercent(value: Long): Int = (value.coerceIn(20L, 100L).toInt() + 2) / 5 * 5

        /** The sliders use even dp. Clamp a backup's full-width number before narrowing it. */
        fun dockSpace(value: Long): Int = value.coerceIn(0, MAX_DOCK_SPACE.toLong()).toInt() / 2 * 2

        /** [drawerBackgroundOpacity] out of the box: solid, the drawer as it always was. */
        const val DEFAULT_DRAWER_BACKGROUND = 1f

        /** [drawerBackgroundColor]'s "Transparent" choice: no colour layer, only the (blurred) wallpaper behind the
         *  drawer. The ARGB of a fully transparent black, which no swatch is. */
        const val DRAWER_COLOR_TRANSPARENT = 0

        /** [smartspaceBackgroundOpacity] out of the box: the dark veil the widget has always had. */
        const val DEFAULT_SMARTSPACE_BACKGROUND = 0.30f

        /** [homeGlassOpacity] out of the box. */
        const val DEFAULT_GLASS_OPACITY = 0.18f

        /** [weatherIconStyle]: the emoji in the text, as always. */
        const val WEATHER_ICON_EMOJI = "emoji"
        /** A drawn icon in colour. */
        const val WEATHER_ICON_COLOR = "color"
        /** The drawn icon, moving for as long as the home screen is shown. */
        const val WEATHER_ICON_ANIMATED = "animated"
        val WEATHER_ICON_STYLES = listOf(WEATHER_ICON_EMOJI, WEATHER_ICON_COLOR, WEATHER_ICON_ANIMATED)

        /** [weatherIconSize]: about an emoji's, */
        const val WEATHER_SIZE_STANDARD = "standard"
        /** twice the text, */
        const val WEATHER_SIZE_LARGE = "large"
        /** and larger still. */
        const val WEATHER_SIZE_XLARGE = "xlarge"
        val WEATHER_SIZES = listOf(WEATHER_SIZE_STANDARD, WEATHER_SIZE_LARGE, WEATHER_SIZE_XLARGE)

        /** [drawerPictureDim] out of the box: none, only the picture shows. */
        const val DEFAULT_DRAWER_PICTURE_DIM = 0f
    }
}
