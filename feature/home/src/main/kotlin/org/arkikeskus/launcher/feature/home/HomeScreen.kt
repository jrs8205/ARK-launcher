package org.arkikeskus.launcher.feature.home

import kotlinx.coroutines.flow.MutableStateFlow
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ContextWrapper
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import org.arkikeskus.launcher.data.PendingWidgetIds
import org.arkikeskus.launcher.data.sweepHostIds
import org.arkikeskus.launcher.data.local.HomeItemEntity
import org.arkikeskus.launcher.model.WallpaperLook
import org.arkikeskus.launcher.model.WidgetPlacement
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.HomeProfile
import org.arkikeskus.launcher.model.folderStyle
import org.arkikeskus.launcher.model.glassTint
import org.arkikeskus.launcher.ui.DefaultLauncher
import org.arkikeskus.launcher.ui.DismissWhenDragMoves
import org.arkikeskus.launcher.ui.DockTarget
import org.arkikeskus.launcher.ui.DragSource
import org.arkikeskus.launcher.ui.EditAppDialog
import org.arkikeskus.launcher.ui.SwipeUpChoice
import androidx.compose.foundation.Image
import org.arkikeskus.launcher.ui.EditIconDialog
import org.arkikeskus.launcher.ui.HomeDragController
import org.arkikeskus.launcher.ui.IconMenuItem
import org.arkikeskus.launcher.ui.IconMenuPopup
import org.arkikeskus.launcher.ui.LauncherIcons
import org.arkikeskus.launcher.ui.LocalAppLaunchSources
import org.arkikeskus.launcher.ui.R as UiR
import org.arkikeskus.launcher.ui.rememberHomeDragController
import org.arkikeskus.launcher.ui.component.LocalAppLabelLines
import org.arkikeskus.launcher.ui.component.LocalAppLabelScale
import org.arkikeskus.launcher.ui.component.LocalIconScale
import org.arkikeskus.launcher.ui.component.LocalIconPack
import org.arkikeskus.launcher.ui.component.LocalIconShape
import org.arkikeskus.launcher.ui.component.LocalThemeAllIcons
import org.arkikeskus.launcher.ui.component.LocalThemedIcons
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.offset
import org.arkikeskus.launcher.model.DockDrawerButton
import org.arkikeskus.launcher.model.LauncherSettings
import kotlin.math.abs
import kotlin.math.roundToInt

/** Which system bars the launcher's window asks to [hide] and to [show] (WindowInsets.Type masks). */
internal data class SystemBarsRequest(val hide: Int, val show: Int)

/** The two hiding settings are independent: each bar follows its own switch. */
internal fun systemBarsRequest(hideStatusBar: Boolean, hideNavigationBar: Boolean): SystemBarsRequest {
    val status = android.view.WindowInsets.Type.statusBars()
    val navigation = android.view.WindowInsets.Type.navigationBars()
    val hide = (if (hideStatusBar) status else 0) or (if (hideNavigationBar) navigation else 0)
    return SystemBarsRequest(hide = hide, show = (status or navigation) and hide.inv())
}

/** The space above and below the workspace in the home column. */
internal val WORKSPACE_VERTICAL_PADDING = 12.dp

/** The space around the dock in the home column. */
internal val DOCK_OUTER_PADDING = 14.dp

/** The themed status bar's least height with the system bar hidden (the cutout's band, when deeper). */
internal val STATUS_ZONE_MIN = 24.dp

/**
 * The workspace's place in the home column: the themed status bar above takes the system bar's inset
 * when it is shown, otherwise the workspace does. No horizontal padding: the grid spans the full width
 * so a "full width" widget (spanX = columns at cellX 0) reaches both screen edges with no side gap.
 */
internal fun Modifier.homeWorkspacePadding(
    showStatusBar: Boolean, dockShown: Boolean, topSpace: Dp = LauncherSettings.DEFAULT_DOCK_TOP_SPACE.dp,
): Modifier =
    then(if (showStatusBar) Modifier else Modifier.statusBarsPadding())
        // Without the dock the workspace is the last thing in the column: it keeps itself above the
        // navigation bar (the dock does that for both when it is shown), so the bottom row of icons
        // never sits on the bar.
        .then(if (dockShown) Modifier else Modifier.navigationBarsPadding())
        .padding(
            top = WORKSPACE_VERTICAL_PADDING,
            bottom = if (dockShown) minOf(topSpace, WORKSPACE_VERTICAL_PADDING) else WORKSPACE_VERTICAL_PADDING,
        )

/** The dock's place in the home column: above the navigation bar, with room all round, lifted by the
 *  user's [bottomSpacing] (issue #24: room under the dock so the thumb reaches it on a tall phone). */
internal fun Modifier.homeDockPadding(
    bottomSpacing: Dp = 0.dp, topSpace: Dp = LauncherSettings.DEFAULT_DOCK_TOP_SPACE.dp,
    sideSpacing: Dp = LauncherSettings.DEFAULT_DOCK_SIDE_SPACE.dp, slotCount: Int = 0,
): Modifier =
    navigationBarsPadding().padding(bottom = bottomSpacing).padding(
        top = (topSpace - WORKSPACE_VERTICAL_PADDING).coerceAtLeast(0.dp),
        bottom = DOCK_OUTER_PADDING,
    ).layout { measurable, constraints ->
        val rowWidth = slotCount * DOCK_SLOT_MIN_WIDTH.roundToPx() + 2 * DOCK_INNER_SIDE.roundToPx() +
            (slotCount - 1).coerceAtLeast(0) * DOCK_SLOT_GAP.roundToPx()
        val side = minOf(sideSpacing.roundToPx(), ((constraints.maxWidth - rowWidth) / 2).coerceAtLeast(0))
        val bar = measurable.measure(constraints.offset(horizontal = -2 * side))
        layout(bar.width + 2 * side, bar.height) { bar.placeRelative(side, 0) }
    }

/**
 * Home screen: a paged [Workspace] of app shortcuts + the dock. All home gestures (icon drag, swipe
 * up/down, long-press settings, page swipe) live inside [Workspace] so they don't fight each other.
 */
@Composable
fun HomeScreen(
    uiState: HomeUiState?,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onManageProfiles: () -> Unit,
    modifier: Modifier = Modifier,
    homeSignals: Flow<Boolean> = emptyFlow(),
    onDrawerDrag: (Float) -> Unit = {},
    onDrawerSettle: (Float) -> Unit = {},
    /** The system took a drawer drag over (gesture navigation's own swipe up): close the drawer again. */
    onDrawerCancel: () -> Unit = {},
    /** The app drawer is open or sliding: the workspace is not at rest (see [Workspace]'s newItems). */
    drawerOpen: Boolean = false,
    dragController: HomeDragController = rememberHomeDragController(),
    /** A package whose widgets another surface (the drawer's popup) asks to see: opens the picker
     *  on that app's widgets, then [onShowWidgetsHandled] clears the request. */
    showWidgetsFor: String? = null,
    onShowWidgetsHandled: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel(),
    chargeGlow: ChargeGlowViewModel = hiltViewModel(),
    wallpaper: WallpaperLook = WallpaperLook(),
) {
    // The system (and the startup benchmarks) learn when home is really up: its rows loaded.
    HomeDrawnReporter(loaded = uiState?.loaded == true)
    if (uiState == null) return
    // Under the launcher's own app drawer nothing on the home screen needs to move (the weather icon rests).
    CompositionLocalProvider(LocalHomeScreenShown provides !drawerOpen) {
    HomeOfActiveProfile(active = uiState.homeProfileId, uiState = uiState) { profile, shown ->
        HomeScreenOfProfile(
            profile = profile,
            uiState = shown,
            wallpaper = wallpaper,
            onOpenDrawer = onOpenDrawer,
            onOpenSettings = onOpenSettings,
            onManageProfiles = onManageProfiles,
            modifier = modifier,
            homeSignals = homeSignals,
            onDrawerDrag = onDrawerDrag,
            onDrawerSettle = onDrawerSettle,
            onDrawerCancel = onDrawerCancel,
            drawerOpen = drawerOpen,
            dragController = dragController,
            showWidgetsFor = showWidgetsFor,
            onShowWidgetsHandled = onShowWidgetsHandled,
            viewModel = viewModel,
            chargeGlow = chargeGlow,
        )
    }
    }
}

/**
 * [HomeScreen] of the home profile [profile], whose state [uiState] is. Everything remembered here is that
 * profile's and starts anew with another (see [HomeOfActiveProfile]).
 *
 * Whatever this screen asks the view model to change in the layout is asked for [profile]. It is the same for
 * as long as this screen lives, so a handler a gesture kept from an earlier composition names it as well; the
 * view model's state can already be the next profile's while this screen still takes the finger's lift, so
 * the profile is never read from there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreenOfProfile(
    wallpaper: WallpaperLook,
    profile: Long,
    uiState: HomeUiState,
    onOpenDrawer: () -> Unit,
    onOpenSettings: () -> Unit,
    onManageProfiles: () -> Unit,
    modifier: Modifier,
    homeSignals: Flow<Boolean>,
    onDrawerDrag: (Float) -> Unit,
    onDrawerSettle: (Float) -> Unit,
    onDrawerCancel: () -> Unit,
    drawerOpen: Boolean,
    dragController: HomeDragController,
    showWidgetsFor: String?,
    onShowWidgetsHandled: () -> Unit,
    viewModel: HomeViewModel,
    chargeGlow: ChargeGlowViewModel,
) {
    val settings = uiState.settings
    // True briefly after a heads-up notification, while the system transiently shows its own status bar
    // over ours; used to blank the themed bar so they don't overlap.
    val headsUpActive by viewModel.headsUpActive.collectAsStateWithLifecycle()
    // First-run intro (fresh installs only) — covers the whole home surface until finished/skipped.
    val showOnboarding by viewModel.showOnboarding.collectAsStateWithLifecycle()
    val leftSwipeAvailable by viewModel.leftSwipeAvailable.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val windowHeightPx = LocalWindowInfo.current.containerSize.height

    // Optionally hide the system status bar and/or navigation bar while the launcher is foreground
    // (immersive home; the app drawer lives in the same window, so it follows). No root needed; the bars
    // return for any other app. Re-applied on every ON_RESUME so returning from another app re-hides
    // them. A swipe from the edge still transiently reveals a hidden bar (Android safety behaviour).
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(settings.hideSystemStatusBar, settings.hideSystemNavigationBar, lifecycleOwner, view) {
        val window = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>().firstOrNull()?.window
        fun apply() {
            val controller = window?.insetsController ?: return
            val request = systemBarsRequest(settings.hideSystemStatusBar, settings.hideSystemNavigationBar)
            if (request.hide != 0) {
                controller.systemBarsBehavior =
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(request.hide)
            }
            if (request.show != 0) controller.show(request.show)
        }
        apply()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) apply()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // READ_PHONE_STATE granted outside onboarding (Settings ▸ Luvat, system app info) has no callback
    // into SignalMonitor — re-check on every resume so the 4G/5G generation label appears when the
    // user comes back home. No-op when the grant state hasn't changed.
    LifecycleResumeEffect(Unit) {
        viewModel.refreshPhonePermission()
        viewModel.refreshShortcutAccess()
        onPauseOrDispose { }
    }

    // First-run onboarding: when we are NOT the default home, surface the system "set default launcher"
    // dialog (RoleManager) so a fresh install — e.g. downloaded from GitHub — can become the launcher like
    // Lawnchair/Launcher3, without adb or hunting through settings. Re-checked on resume.
    var isDefaultLauncher by remember { mutableStateOf(DefaultLauncher.isDefault(context)) }
    val setDefaultLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { isDefaultLauncher = DefaultLauncher.isDefault(context) }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) isDefaultLauncher = DefaultLauncher.isDefault(context)
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // The single Pixel-style long-press menu, anchored to the long-pressed icon.
    var menuTarget by remember { mutableStateOf<AppMenuTarget?>(null) }
    // A tapped app opens with a zoom from its icon (AppLaunchSources).
    val launchSources = LocalAppLaunchSources.current
    val launchApp: (AppItem) -> Unit = { app ->
        if (app.packageName == context.packageName) onOpenSettings() else viewModel.launch(app, launchSources?.take(app))
    }
    // An icon's menu opens as the icon lifts; pulling the icon on closes it (issue #12).
    DismissWhenDragMoves(dragController) { menuTarget = null }
    var renameTarget by remember { mutableStateOf<AppItem?>(null) }
    // A pinned shortcut whose icon is being edited (issue #23): a still long-press on it.
    var editingShortcut by remember { mutableStateOf<PlacedShortcut?>(null) }
    var openFolderId by remember { mutableStateOf<Long?>(null) }
    // Where the open folder's icon is (root coordinates): its card opens by it.
    var openFolderBounds by remember { mutableStateOf<Rect?>(null) }
    // Empty-area long-press options popup (anchor + whether it flips above the press point).
    var homeOptions by remember { mutableStateOf<Pair<IntOffset, Boolean>?>(null) }
    // Page the workspace should show after a page was added or removed from the empty-area menu.
    val pageRequests = remember { MutableSharedFlow<Int>(extraBufferCapacity = 1) }
    val defaultFolderName = stringResource(UiR.string.folder_default_name)
    val drawn by rememberUpdatedState(uiState)

    fun dropOnDock(app: AppItem, target: DockTarget, source: DragSource) {
        if (drawn.homeProfileId != profile) return
        val from = viewModel.dockDropContainer(source, openFolderId)
        when (target) {
            is DockTarget.Onto -> drawn.dockEntries.getOrNull(target.index)?.let {
                viewModel.dropAppOnDockTile(app, from, it.rowId, defaultFolderName, profile)
            }
            is DockTarget.Between -> when (source) {
                DragSource.Home -> viewModel.moveToDock(app, target.index, drawn.drawnDockIds, profile)
                DragSource.Folder -> openFolderId?.let { viewModel.moveFolderAppToDock(app, it, target.index, drawn.drawnDockIds, profile) }
                DragSource.Drawer, DragSource.Dock -> viewModel.addToDockAt(app, target.index, drawn.drawnDockIds, profile)
            }
        }
    }

    suspend fun dropShortcutOnDock(row: Long, from: Long, target: DockTarget): Boolean {
        if (drawn.homeProfileId != profile) return false
        return when (target) {
            is DockTarget.Onto -> drawn.dockEntries.getOrNull(target.index)?.let {
                viewModel.dropOnTile(row, from, it.rowId, HomeItemEntity.DOCK, defaultFolderName, profile).await()
            } ?: false
            is DockTarget.Between -> viewModel.moveShortcutToDock(row, from, target.index, drawn.drawnDockIds, profile).await()
        }
    }

    val widgetHost = LocalAppWidgetHost.current
    val widgetConfigLauncher = LocalWidgetConfigLauncher.current
    val widgetReconfigureLauncher = LocalWidgetReconfigureLauncher.current
    // Bumped when the system reports a provider change: host views that could not be created (the
    // provider info was missing while its app was being updated) are tried again.
    val widgetProviderGeneration by (
        (widgetHost as? LauncherWidgetHost)?.providerGeneration ?: remember { MutableStateFlow(0) }
        ).collectAsStateWithLifecycle()
    val appWidgetManager = remember { AppWidgetManager.getInstance(context) }
    val profiles = uiState.profiles
    var switchPlacement by remember { mutableStateOf<WidgetPlacement?>(null) }
    var profileMenu by remember { mutableStateOf(false) }
    var showWidgetPicker by remember { mutableStateOf(false) }
    // The package an icon's Widgets row opened the picker on; null for the full gallery.
    var widgetPickerPackage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(showWidgetsFor) {
        val pkg = showWidgetsFor ?: return@LaunchedEffect
        widgetPickerPackage = pkg
        showWidgetPicker = true
        onShowWidgetsHandled()
    }
    val widgetDrag = remember(dragController) { WidgetDragController(dragController) }
    val widgetScope = rememberCoroutineScope()
    var liveBindId by remember { mutableStateOf<Int?>(null) }
    fun widgetMessage(message: Int) {
        android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
    }
    // What the ViewModel could not do for the user (e.g. the home screen is full), shown once each.
    LaunchedEffect(viewModel) {
        viewModel.homeSwitchMessages.collect { widgetMessage(it) }
    }
    LaunchedEffect(viewModel) {
        viewModel.notices.collect { widgetMessage(it.message) }
    }
    // And what is owed to the user until a screen has shown it: a profile that could not be opened.
    LeftProfileNotice(
        viewModel.leftHomeProfile,
        onScreen = !drawerOpen,
        show = ::widgetMessage,
        shown = viewModel::profileNoticeShown,
    )

    // Pending widget across the bind/configure result steps. [restoreRowId] non-null → this is a
    // RESTORE (re-bind an existing placeholder row) rather than adding a brand-new widget.
    // Saveable: while the system bind dialog or the widget's own config activity is in front, the
    // launcher is a killable background process — a plain remember lost the bind on process death
    // and the user's widget silently never appeared.
    var pendingWidget by rememberSaveable(stateSaver = PendingWidgetBindSaver) {
        mutableStateOf<PendingWidgetBind?>(null)
    }

    // Persistent, page-independent host views: created once per placed widget id and kept alive so the
    // AppWidgetHost listener is never lost when a pager page scrolls off-screen. A lost listener drops a
    // collection widget's deferred row update (notifyAppWidgetViewDataChanged) — the empty-WhatsApp bug.
    // Mirrors Launcher3's LauncherWidgetHolder keeping every host view registered for the app's lifetime.
    val widgetViews = remember { mutableStateMapOf<Int, android.appwidget.AppWidgetHostView>() }
    val widgetScrollableById = remember { mutableStateMapOf<Int, Boolean>() }
    val widgetSizeReporter = remember { WidgetSizeReporter() }
    // Frees AppWidgetHost ids that no home_items row holds. The host ids AND the in-flight bind are
    // snapshotted BEFORE the (suspending) DB query: an id allocated, or a bind finished, while the
    // query runs is absent from the snapshot or excluded, so it can never be swept. An id another
    // app's widget request holds (PendingWidgetIds: its bind dialog may be open right now) is left
    // alone too, and the whole sweep — with [then], the startup's reverse direction — runs under the
    // request's guard, so a request can't allocate or store an id half-way through it. Returns the
    // snapshot, or null when the host can't be read.
    suspend fun sweepUnusedHostIds(
        host: android.appwidget.AppWidgetHost,
        then: suspend (Set<Int>) -> Unit = {},
    ): Set<Int>? = PendingWidgetIds.shared.sweepHostIds(
        hostIds = { runCatching { host.appWidgetIds }.getOrNull() },
        rowIds = { viewModel.boundWidgetIds() },
        keep = { setOfNotNull(pendingWidget?.appWidgetId) },
        delete = { id -> runCatching { host.deleteAppWidgetId(id) } },
        then = then,
    )
    val placedWidgetIds = remember(uiState.entries) {
        uiState.entries.filterIsInstance<PlacedWidget>().map { it.appWidgetId }.toSet()
    }
    LaunchedEffect(placedWidgetIds, widgetHost, widgetProviderGeneration) {
        val host = widgetHost ?: return@LaunchedEffect
        placedWidgetIds.forEach { id ->
            if (widgetViews[id] == null) {
                val info = appWidgetManager.getAppWidgetInfo(id)
                if (info != null) {
                    runCatching {
                        // Mark the widget as living on the HOME screen up front — some providers
                        // (WhatsApp's chat list) won't populate until the host category is set. Only
                        // when it isn't set yet: every update is a broadcast the provider redraws on.
                        val category = appWidgetManager.getAppWidgetOptions(id)
                            .getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, 0)
                        if (category != AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN) {
                            appWidgetManager.updateAppWidgetOptions(
                                id,
                                android.os.Bundle().apply {
                                    putInt(
                                        AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY,
                                        AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN,
                                    )
                                },
                            )
                        }
                        val v = host.createView(context, id, info)
                        v.setPadding(0, 0, 0, 0)
                        v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                            widgetScrollableById[id] = v.containsScrollableCollection()
                        }
                        widgetScrollableById[id] = v.containsScrollableCollection()
                        widgetViews[id] = v
                    }
                }
            }
        }
        val gone = widgetViews.keys - placedWidgetIds
        gone.forEach {
            widgetViews.remove(it)
            widgetScrollableById.remove(it)
            widgetSizeReporter.forget(it)
        }
        // Rows that vanished (a restore replaced the layout, a provider was uninstalled) left their
        // host ids allocated until the next start, and providers kept updating widgets nobody shows.
        if (gone.isNotEmpty()) sweepUnusedHostIds(host)
    }

    // One-shot at startup: free any AppWidgetHost ids with no home_items row — e.g. the old bound ids
    // left over after a full backup restore replaced the layout — so the host doesn't leak widget ids.
    LaunchedEffect(widgetHost) {
        val host = widgetHost ?: return@LaunchedEffect
        // The reverse direction: DB rows bound to ids this host never allocated — what a Google Auto
        // Backup / device-transfer restore leaves behind (the Room DB carries the OLD device's ids).
        // Unbind them into tap-to-set-up placeholders instead of invisible dead zones on the grid.
        sweepUnusedHostIds(host) { hostIds ->
            val validIds = hostIds.toMutableSet()
            pendingWidget?.appWidgetId?.let { validIds.add(it) }
            viewModel.unbindStaleWidgets(validIds)
        }
    }

    fun finishWidget(bind: PendingWidgetBind) {
        widgetScope.launch {
            // The allocated id and the layout row must reach a consistent state even if the Activity
            // is destroyed while Room is writing. Process death is recovered by the saved bind state.
            withContext(NonCancellable) {
                val saved = runCatching {
                    // For the profile the widget was chosen on, which the bind carries: binding and setting a
                    // widget up happen in the system's dialogs, and the profile can be switched meanwhile. Not
                    // stored then, and the id is freed below.
                    if (bind.restoreRowId != null) {
                        viewModel.bindRestoredWidget(bind.restoreRowId, bind.appWidgetId, bind.profile)
                    } else {
                        val target = bind.placement ?: return@runCatching false
                        viewModel.addWidgetAt(bind.appWidgetId, bind.provider.provider.flattenToString(), null, target, bind.profile)
                    }
                }.getOrDefault(false)
                if (!saved) {
                    runCatching { widgetHost?.deleteAppWidgetId(bind.appWidgetId) }
                    widgetMessage(R.string.widget_add_failed)
                }
                if (pendingWidget?.appWidgetId == bind.appWidgetId) pendingWidget = null
            }
        }
    }

    val reconfigureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { /* the widget reconfigures itself via RemoteViews; no DB change needed */ }

    fun configureOrFinish(bind: PendingWidgetBind) {
        // Launch the configuration activity through the SYSTEM (Activity-routed), not a raw
        // ACTION_APPWIDGET_CONFIGURE Intent, so the framework records the widget as configured.
        // Otherwise some providers (WhatsApp's auth-gated chat widget) stay "configuration pending" and
        // never populate. If there's no config activity, finish immediately.
        val launcher = widgetConfigLauncher
        if (bind.provider.configure != null && launcher != null) {
            pendingWidget = bind
            launcher(bind.appWidgetId) { ok ->
                val p = pendingWidget
                if (p != null) {
                    if (ok) finishWidget(p)
                    else { widgetHost?.deleteAppWidgetId(p.appWidgetId); pendingWidget = null }
                }
            }
        } else {
            finishWidget(bind)
        }
    }

    val bindLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val p = pendingWidget
        if (p != null) {
            if (result.resultCode == android.app.Activity.RESULT_OK) configureOrFinish(p)
            else { widgetHost?.deleteAppWidgetId(p.appWidgetId); pendingWidget = null }
        }
    }

    // Allocate an id and bind [provider] (silently if allowed, else via the system bind dialog), then
    // configure. [restoreRowId] != null re-binds an existing placeholder row instead of adding a new one.
    fun startBind(provider: AppWidgetProviderInfo, restoreRowId: Long?, placement: WidgetPlacement? = null) {
        // Guards a double tap. Only a bind started by THIS process blocks: [pendingWidget] is saveable,
        // so one whose result never arrives would otherwise refuse every later add, silently, forever.
        if (pendingWidget != null && pendingWidget?.appWidgetId == liveBindId) return
        val host = widgetHost ?: return
        val id = runCatching { host.allocateAppWidgetId() }.getOrElse {
            widgetMessage(R.string.widget_add_failed)
            return
        }
        val bind = PendingWidgetBind(id, provider, restoreRowId, placement, profile)
        liveBindId = id
        pendingWidget = bind
        val bound = runCatching { appWidgetManager.bindAppWidgetIdIfAllowed(id, provider.profile, provider.provider, null) }.getOrDefault(false)
        if (bound) {
            configureOrFinish(bind)
        } else {
            pendingWidget = bind
            val intent = android.content.Intent(AppWidgetManager.ACTION_APPWIDGET_BIND).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider.provider)
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, provider.profile)
            }
            runCatching { bindLauncher.launch(intent) }
                .onFailure { host.deleteAppWidgetId(id); pendingWidget = null }
        }
    }

    fun addWidget(choice: WidgetChoice, placement: WidgetPlacement) {
        showWidgetPicker = false
        when (choice) {
            is WidgetChoice.App -> startBind(choice.provider, restoreRowId = null, placement = placement)
            is WidgetChoice.Builtin -> if (choice.type == HomeItemEntity.BUILTIN_PROFILE_SWITCH) {
                switchPlacement = placement
            } else widgetScope.launch {
                val ok = runCatching { viewModel.addWidgetAt(null, null, choice.type, placement, profile) }.getOrDefault(false)
                if (!ok) widgetMessage(R.string.widget_add_failed)
            }
        }
    }

    // Re-bind a restored placeholder: resolve its provider info, then run the same bind/configure flow
    // targeting its existing row. If the provider's app is gone (uninstalled after restore), no-op.
    fun startRestoreWidget(pending: PendingWidget) {
        val provider = appWidgetManager.installedProviders.firstOrNull { it.provider == pending.provider } ?: return
        startBind(provider, restoreRowId = pending.rowId)
    }

    // A config result that arrived after process death: [pendingWidget] survived (saveable) but the
    // result callback died with the old process — LauncherActivity parks the outcome here instead.
    val orphanConfigResult = LocalOrphanWidgetConfigResult.current
    LaunchedEffect(orphanConfigResult) {
        orphanConfigResult?.collect { ok ->
            if (ok == null) return@collect
            orphanConfigResult.value = null
            val p = pendingWidget
            if (p != null) {
                if (ok) {
                    finishWidget(p)
                } else {
                    widgetHost?.deleteAppWidgetId(p.appWidgetId)
                    pendingWidget = null
                }
            }
        }
    }

    // Shared drag state spanning the workspace, dock and drawer (Launcher3-style drag layer/controller).
    // Created by LauncherShell and passed in so the app drawer can drag onto home; falls back to a
    // local one when HomeScreen is used standalone (previews/tests).
    // The shell outlives the home it shares this controller with. A lifted item and its drop
    // zones belong to the departing home, including the interval before the next layout is ready.
    DisposableEffect(dragController) {
        dragController.dockTileAccepts = { index ->
            val tile = drawn.dockEntries.getOrNull(index)
            val shortcutId = dragController.draggedShortcutId
            val folder = openFolderId
            when {
                tile == null -> false
                dragController.source == DragSource.Folder && tile.rowId == folder -> false
                shortcutId != null -> {
                    val shortcut = drawn.shortcutByRow(shortcutId)
                    shortcut != null && when (tile) {
                        is DockShortcut -> tile.shortcut.iconKey != shortcut.iconKey
                        is DockFolder -> tile.folder.children.none { it is FolderChild.Shortcut && it.shortcut.iconKey == shortcut.iconKey }
                        is DockApp -> true
                    }
                }
                tile is DockApp -> tile.app.key != dragController.draggedApp?.key || dragController.source == DragSource.Folder
                else -> true
            }
        }
        onDispose {
            dragController.cancel()
            dragController.gridBounds = Rect.Zero
            dragController.removeBounds = Rect.Zero
            dragController.dockTileAccepts = { false }
            dragController.dockHasSpace = false
        }
    }
    SideEffect {
        dragController.dockItemCount = uiState.dockEntries.size
        dragController.dockHasSpace = settings.dockEnabled && uiState.dockEntries.size < settings.dockColumns
    }
    // A drag that starts moving dismisses the menu (so the menu and drop bar never coexist).
    LaunchedEffect(dragController.moving) {
        if (dragController.moving) menuTarget = null
    }
    // Pressing HOME (onNewIntent → homeSignals) returns to a clean home: dismiss every open popup /
    // overlay — on every signal, also when coming home from an app. Without this the long-press app
    // menu and the empty-area options popup lingered until the user pressed Back — a Compose Popup
    // doesn't react to HOME on its own. (Workspace separately uses homeSignals to scroll back to
    // page 0, but only on an alreadyOnHome press; a SharedFlow feeds both collectors.)
    LaunchedEffect(homeSignals) {
        homeSignals.collect {
            profileMenu = false
            switchPlacement = null
            menuTarget = null
            homeOptions = null
            renameTarget = null
            editingShortcut = null
            openFolderId = null
            showWidgetPicker = false
            widgetDrag.cancel()
        }
    }

    // Notification badges (empty when disabled), and whether to render the count or a plain dot.
    val badges = if (settings.showNotificationDots) uiState.badges else emptyMap()
    val badgeShowCount = settings.notificationDotCount
    val badgeScale = settings.notificationDotScale

    // What is behind the home screen's cards: the wallpaper's colour and the glass layer over it, whose
    // place in the window its own modifier reports (the cards choose readable text by it).
    val glassPanelBounds = remember { GlassPanelBounds() }
    val wallpaperColor = rememberWallpaperColor()
    val glassOpacity = if (settings.homeGlassPanel) settings.homeGlassOpacity else null
    val homeBackdrop = remember(wallpaperColor, glassOpacity) { HomeBackdrop(wallpaperColor, glassOpacity, glassPanelBounds) }

    val auto = settings.automaticHomeLabels
    val glass = glassOpacity?.let(::glassTint)
    val gridInk = homeLabelColor(settings, wallpaper, glass?.top ?: 0f)
    val dockPlate = settings.dockBackgroundOpacity
    val dockInk = if (dockPlate <= 0f) gridInk else homeLabelColor(settings, wallpaper, glass?.bottom ?: 0f, dockPlate)
    val widgetWallpaper = wallpaper.takeIf { auto && !settings.widgetTonalBackground }

    // All app icons on home (workspace, dock, folders) honour the themed-icons setting and the
    // user's app-label text-size multiplier.
    CompositionLocalProvider(
        LocalTonalWidgets provides settings.widgetTonalBackground,
        LocalAutomaticWidgetWallpaper provides widgetWallpaper,
        LocalSmartspaceStyle provides settings.smartspaceStyle(),
        LocalHomeBackdrop provides homeBackdrop,
        LocalThemedIcons provides settings.useThemedIcons,
        LocalThemeAllIcons provides settings.themeAllIcons,
        LocalIconPack provides settings.iconPackPackage,
        LocalIconShape provides settings.iconShape,
        LocalAppLabelScale provides settings.appLabelTextScale,
        LocalIconScale provides settings.iconScale,
        LocalPageSwitchSpeed provides settings.pageSwitchSpeed,
        LocalAppLabelLines provides if (settings.twoLineHomeLabels) 2 else 1,
        // Force the workspace left-to-right even in RTL locales (ar/he/fa/ur). The grid renders with
        // RTL-aware Modifier.offset {} but the drag/drop, drop-ring and popup-anchor math is all
        // absolute left-origin, so under RTL they disagree and a drop lands in the mirrored cell.
        // Pinning LTR keeps render + touch consistent; the drawer/settings keep their natural RTL.
        LocalLayoutDirection provides LayoutDirection.Ltr,
    ) {
    // This Box's top-left in root coords: the floating copy of a dock folder below is placed from the
    // finger's root position, which the drag controller publishes.
    var homeOrigin by remember { mutableStateOf(Offset.Zero) }
    var homeWidthPx by remember { mutableIntStateOf(0) }
    Box(
        modifier = modifier
            .fillMaxSize()
            // The glass layer covers the whole screen, edge to edge: under the status bar above and the dock and
            // the navigation bar below, behind everything home draws. It is part of home, so it fades with it
            // under the rising drawer.
            .then(if (settings.homeGlassPanel) Modifier.homeGlassPanel(settings.homeGlassOpacity, glassPanelBounds) else Modifier)
            .onGloballyPositioned {
                homeOrigin = it.positionInRoot()
                homeWidthPx = it.size.width
            }
            // Root-level, Initial-pass swipe detector: a flick up/down anywhere on home (over icons,
            // folders, shortcuts or the dock — not just empty space) drives the drawer/notifications.
            .pixelHomeSwipe(
                // All home gestures pause while the first-run intro covers the screen — this
                // detector runs in the Initial pass on the ROOT, so it would otherwise catch a
                // vertical swipe before the intro overlay could swallow it.
                // Paused likewise while a folder is open: the card is composed inside this Box, so a
                // scroll of its grid, or a vertical slip before a hold completes, would otherwise
                // open the drawer or the shade through it.
                swipeUpForDrawer = settings.swipeUpForDrawer && !showOnboarding && openFolderId == null,
                swipeDownForNotifications = settings.swipeDownForNotifications && !showOnboarding && openFolderId == null,
                dragController = dragController,
                onDrawerDrag = onDrawerDrag,
                onDrawerSettle = onDrawerSettle,
                onDrawerCancel = onDrawerCancel,
                // Gesture navigation: the system's own swipe up starts in its bottom gesture zone, the
                // mandatory system-gesture inset; a touch from there is never ours (see
                // startsInBottomGestureZone). Zero with three-button navigation under an opaque bar.
                bottomGestureZonePx = WindowInsets.mandatorySystemGestures.getBottom(LocalDensity.current).toFloat(),
                onOpenNotifications = { NotificationShade.expand(context) },
                // Left-edge action: a right-drag on the leftmost page launches the configured app.
                leftEdgeEnabled = leftSwipeAvailable && !showOnboarding && openFolderId == null,
                atLeftEdge = { dragController.currentPage == 0 },
                onLeftEdgeAction = { viewModel.onLeftSwipe(launchApp) },
                // Issue #17 (opt-in): a swipe up from a home folder icon opens the folder's first app.
                folderSwipeOpensFirstApp = settings.folderSwipeOpensFirstApp && !showOnboarding && openFolderId == null,
                onFolderSwipeUp = { id ->
                    uiState.entries.filterIsInstance<PlacedFolder>().firstOrNull { it.id == id }?.children?.firstOrNull()?.let { child ->
                        when (child) {
                            is FolderChild.App -> launchApp(child.app)
                            is FolderChild.Shortcut -> viewModel.launchShortcut(child.shortcut)
                        }
                    }
                },
                // "Swipe up opens" (Edit): a swipe up from a home or dock app icon opens the app chosen for it.
                appSwipeUpTargets = if (!showOnboarding && openFolderId == null) uiState.swipeUpTargets else emptyMap(),
                onAppSwipeUp = { launchApp(it) },
                appSwipeDownTargets = if (!showOnboarding && openFolderId == null) uiState.swipeDownTargets else emptyMap(),
                onAppSwipeDown = { launchApp(it) },
                iconSwipeDistance = settings.iconSwipeDistance,
            ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (settings.showStatusBar) {
                val density = LocalDensity.current
                // The status-bar zone height: use the display-cutout band (≈ system status bar height,
                // and non-zero even when the system bar is hidden), with a sane fallback for no-cutout
                // devices. Lets the themed bar sit in the cutout band, beside a centred punch-hole.
                val statusZone = with(density) {
                    WindowInsets.displayCutout.getTop(this).toDp()
                }.coerceAtLeast(STATUS_ZONE_MIN)
                // Height of the still-visible system status bar; reserved as internal top padding so the
                // themed bar's scrim can extend up behind it to the top edge (no gap on tall-status-bar
                // phones like the Pixel 10 Pro) while the glyphs sit below the system bar.
                val systemBarInset = with(density) {
                    WindowInsets.statusBars.getTop(this).toDp()
                }
                // Blank the themed bar whenever the system status bar sits (or is about to sit) on top of
                // it, so the two never overlap:
                //  - systemBarInset > 0: the system bar takes real layout space — a permanent show
                //    (freeform/desktop windowing, lock-task) or a frame of our own hide/show animation.
                //  - headsUpActive: a heads-up notification TRANSIENTLY reveals the system bar OVER our
                //    content; WindowManager deliberately withholds that reveal from WindowInsets to keep the
                //    layout stable (verified against AOSP), so it can't be seen via insets — we detect it
                //    from our own NotificationListener instead and blank the bar for the heads-up window.
                val suppressThemedBar =
                    settings.hideSystemStatusBar && (systemBarInset > 0.dp || headsUpActive)
                StatusBar(
                    // Only align to the camera cutout when we own the top zone (system bar hidden).
                    alignToCutout = settings.hideSystemStatusBar,
                    scrimAlpha = settings.statusBarScrimOpacity,
                    chargeAnimation = settings.chargingAnimation,
                    // When hidden we own the whole top zone (no inset, self-aligns to the cutout);
                    // otherwise reserve the system bar's height so the scrim fills it and glyphs clear it.
                    topInset = if (settings.hideSystemStatusBar) 0.dp else systemBarInset,
                    modifier = Modifier.testTag("homeMenuStatusBar")
                        .then(if (suppressThemedBar) Modifier else Modifier.homeMenuHold(dragController, above = false) { anchor, above ->
                            homeOptions = anchor to above
                        })
                        .fillMaxWidth()
                        // Blank with alpha, NOT by leaving composition: the bar is the Column sibling
                        // that pushes the workspace down, so removing it would jump the whole grid up
                        // for the heads-up window and back — and let the top row sit under a
                        // force-shown system bar. Only the pixels must vanish; the slot stays.
                        .graphicsLayer { alpha = if (suppressThemedBar) 0f else 1f }
                        // When the system bar is hidden, occupy its zone at the very top (replacing it).
                        // Otherwise the scrim + topInset (inside StatusBar) handle the system-bar band, so
                        // no external statusBarsPadding here — that padding is what left the scrim gap.
                        .then(
                            if (settings.hideSystemStatusBar) Modifier.heightIn(min = statusZone)
                            else Modifier,
                        ),
                )
            }
            val lockNeedsServiceMsg = stringResource(R.string.double_tap_lock_needs_service)
            WallpaperLabels(gridInk, auto) { Workspace(
                profiles = profiles,
                onSwitchProfile = { viewModel.switchFromHome(profile, it) },
                onMissingProfile = { widgetMessage(R.string.profile_switch_missing) },
                pageCount = uiState.pageCount,
                columns = settings.homeColumns,
                rows = settings.homeRows,
                entries = uiState.entries,
                badges = badges,
                badgeShowCount = badgeShowCount,
                badgeScale = badgeScale,
                showLabels = settings.showHomeLabels,
                showFolderNames = settings.showHomeFolderNames,
                labelColor = gridInk,
                showPageIndicator = settings.showPageIndicator,
                pageIndicatorInk = gridInk,
                widgetEdgesAlignWithIcons = settings.widgetEdgesAlignWithIcons,
                homePageMarker = settings.homePageMarker,
                infiniteScroll = settings.infiniteScroll,
                wallpaperScroll = if (uiState.loaded) settings.wallpaperScroll else null,
                // Same condition as pixelHomeSwipe's left-edge gesture above: while it owns the
                // right-drag on page 0, page 0 must not wrap back.
                leftEdgeActionEnabled = leftSwipeAvailable && !showOnboarding,
                locked = settings.desktopLocked,
                homeSignals = homeSignals,
                homePage = if (uiState.loaded) uiState.homePage else null,
                pageRequests = pageRequests,
                dragController = dragController,
                widgetDragController = widgetDrag,
                onAddWidget = ::addWidget,
                onAppClick = launchApp,
                onAppMenu = { app, anchor, above -> menuTarget = AppMenuTarget(app, anchor, DragSource.Home, above) },
                onMove = { app, page, cellX, cellY -> viewModel.moveItem(app, page, cellX, cellY, profile) },
                onMoveFolder = { folderId, page, cellX, cellY -> viewModel.moveFolder(folderId, page, cellX, cellY, profile) },
                onDropOnDock = { app, target -> dropOnDock(app, target, DragSource.Home) },
                onMoveFolderToDock = { folderId, index -> viewModel.moveFolderToDock(folderId, index, drawn.drawnDockIds, profile) },
                // An icon dragged to the remove area: for this screen's profile, the one the drag began on.
                onRemoveFromHome = { viewModel.removeFromHome(it, profile) },
                onOpenFolder = { folder, bounds ->
                    openFolderBounds = bounds
                    openFolderId = folder.id
                },
                onLaunchShortcut = { viewModel.launchShortcut(it) },
                onRemoveShortcut = { viewModel.removeShortcut(it, profile) },
                onEditShortcut = { editingShortcut = it },
                onDropOnTile = { row, target -> viewModel.dropOnTile(row, HomeItemEntity.HOME, target, HomeItemEntity.HOME, defaultFolderName, profile).await() },
                onShortcutToDock = { row, target -> dropShortcutOnDock(row, HomeItemEntity.HOME, target) },
                onRemoveFolder = { viewModel.removeFolder(it, profile) },
                onCreateFolder = { target, dropped -> viewModel.createFolder(target, dropped, defaultFolderName, profile) },
                onAddToFolder = { app, folderId -> viewModel.addToFolder(app, folderId, profile) },
                onEmptyAreaMenu = { anchor, above -> homeOptions = anchor to above },
                onEmptyAreaDoubleTap = {
                    // `settings` is this composition's value; Workspace reads the latest lambda via
                    // rememberUpdatedState, so a toggled setting takes effect without a restart.
                    if (settings.doubleTapToLock && !LockAccessibilityService.lock()) {
                        android.widget.Toast.makeText(
                            context,
                            lockNeedsServiceMsg,
                            android.widget.Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                onRemoveWidget = { rowId, appWidgetId ->
                    // The row first, and the host id only once it has gone: a row that stays (the profile was
                    // switched meanwhile) keeps its widget. A built-in widget has no host id to free
                    // (appWidgetId == null).
                    viewModel.removeWidget(rowId, profile) { appWidgetId?.let { widgetHost?.deleteAppWidgetId(it) } }
                },
                onRestorePendingWidget = { startRestoreWidget(it) },
                // A pending placeholder has no allocated host id yet, so just drop its row.
                onRemovePendingWidget = { viewModel.removeWidget(it, profile) },
                onSetWidgetBounds = { rowId, page, cellX, cellY, spanX, spanY ->
                    viewModel.setWidgetBounds(rowId, page, cellX, cellY, spanX, spanY, profile)
                },
                onReconfigureWidget = { id ->
                    val info = appWidgetManager.getAppWidgetInfo(id)
                    val configure = info?.configure
                    if (configure != null) {
                        // Through the host first: the system starts the activity on the provider's
                        // behalf, so one that is not exported opens too (a raw intent is refused
                        // there, and nothing opened). The raw intent stays as the fallback.
                        val throughHost = widgetReconfigureLauncher?.invoke(id) == true
                        if (!throughHost) {
                            runCatching {
                                reconfigureLauncher.launch(
                                    android.content.Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                                        .setComponent(configure)
                                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                                )
                            }
                        }
                    }
                },
                widgetViews = widgetViews,
                widgetProviderGeneration = widgetProviderGeneration,
                widgetScrollableById = widgetScrollableById,
                widgetSizeReporter = widgetSizeReporter,
                drawerOpen = drawerOpen,
                chrome = workspaceChrome(settings, uiState.pageCount, LocalDensity.current.fontScale, uiState.dockEntries.size),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .homeWorkspacePadding(settings.showStatusBar, settings.dockEnabled, settings.dockTopSpace.dp),
            ) }

            // Show the dock whenever it's enabled — even with no favorites yet — so a fresh install
            // can be populated by dragging apps onto it (there is no "add to dock" menu item).
            if (settings.dockEnabled) {
                WallpaperLabels(dockInk, auto) { Dock(
                    entries = uiState.dockEntries,
                    drawerButton = settings.dockDrawerButton,
                    onOpenDrawer = onOpenDrawer,
                    badges = badges,
                    badgeShowCount = badgeShowCount,
                    badgeScale = badgeScale,
                    showLabels = settings.showDockLabels,
                    showFolderNames = settings.showHomeFolderNames,
                    labelColor = dockInk,
                    backgroundAlpha = settings.dockBackgroundOpacity,
                    locked = settings.desktopLocked,
                    dragController = dragController,
                    onAppClick = launchApp,
                    onShortcutClick = viewModel::launchShortcut,
                    onEditShortcut = { editingShortcut = it },
                    onRemoveShortcut = { viewModel.removeFolderShortcut(it, HomeItemEntity.DOCK, profile) },
                    onShortcutDropOnTile = { row, target -> widgetScope.launch { dropShortcutOnDock(row, HomeItemEntity.DOCK, target) } },
                    onMoveShortcutToHome = { row, page, x, y ->
                        val target = drawn.entries.find { it.page == page && it.cellX == x && it.cellY == y }?.folderDropTargetId
                        viewModel.moveDockShortcutToHome(row, page, x, y, target, defaultFolderName, profile)
                    },
                    onReorder = { viewModel.reorderDock(it, profile) },
                    onMoveToHome = { app, page, cellX, cellY -> viewModel.moveToHome(app, page, cellX, cellY, defaultFolderName, dragController.shownShortcutAt(page, cellX, cellY), profile) },
                    onRemoveFromDock = { viewModel.removeFromDock(it, profile) },
                    onAppMenu = { app, anchor -> menuTarget = AppMenuTarget(app, anchor, DragSource.Dock, anchor.y > windowHeightPx / 2) },
                    onOpenFolder = { folder, bounds ->
                    openFolderBounds = bounds
                    openFolderId = folder.id
                },
                    onMoveFolderToHome = { folderId, page, cellX, cellY ->
                        widgetScope.launch { viewModel.moveDockFolderToHome(folderId, page, cellX, cellY, profile) }
                    },
                    onRemoveFolder = { viewModel.removeFolder(it, profile) },
                    onDropOnTile = { app, target -> dropOnDock(app, target, DragSource.Dock) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .homeDockPadding(
                            bottomSpacing = settings.dockBottomSpacing.dp,
                            topSpace = settings.dockTopSpace.dp,
                            sideSpacing = settings.dockSideSpace.dp,
                            slotCount = uiState.dockEntries.size + if (settings.dockDrawerButton == DockDrawerButton.OFF) 0 else 1,
                        ),
                ) }
            }
        }

        // A lifted folder on the move: a dock folder on its way to the grid, or a home folder on its
        // way to the dock. The shell draws only app icons, and the grid's own copy would be covered by
        // the dock (composed after it) right at the drop zone, so the floating copy is drawn here,
        // following the finger's root position, above the workspace and the dock.
        val liftedFolderSource = dragController.source
        val liftedDockFolder = dragController.draggedFolderId
            ?.takeIf { dragController.moving && (liftedFolderSource == DragSource.Dock || liftedFolderSource == DragSource.Home) }
            ?.let { id ->
                uiState.dockEntries.filterIsInstance<DockFolder>().firstOrNull { it.rowId == id }?.folder
                    ?: uiState.entries.filterIsInstance<PlacedFolder>().firstOrNull { it.id == id }
            }
        if (liftedDockFolder != null) {
            WallpaperLabels(gridInk, auto) { LiftedFolderImage(
                folder = liftedDockFolder,
                finger = { dragController.rootPosition - homeOrigin },
                iconScale = settings.iconScale,
                // The label's room: a grid cell's width (the workspace spans the host edge to edge).
                tileWidth = with(LocalDensity.current) { (homeWidthPx / settings.homeColumns.coerceAtLeast(1)).toDp() },
                // The copy looks like the tile it left: with its label on home, without in the dock.
                showLabel = liftedFolderSource == DragSource.Home && settings.showHomeLabels,
                showName = settings.showHomeFolderNames,
                labelColor = gridInk,
            ) }
        }

        // The charging animation's glow: over the home surfaces, under the open folder's card.
        ChargeGlowLayer(enabled = settings.chargingAnimation, viewModel = chargeGlow)

        // The open folder: a card in this window (so a drag can leave it for the home surfaces),
        // composed before the remove pill so the pill draws over the fading card.
        val openFolder = openFolderId?.let { id ->
            uiState.entries.filterIsInstance<PlacedFolder>().firstOrNull { it.id == id }
                ?: uiState.dockEntries.filterIsInstance<DockFolder>().firstOrNull { it.rowId == id }?.folder
        }
        // Close the card if the folder dissolved (dropped to one app) while it was open.
        LaunchedEffect(openFolderId, openFolder == null) {
            if (openFolderId != null && openFolder == null) openFolderId = null
        }
        if (openFolder != null) {
            FolderCard(
                folder = openFolder,
                badges = badges,
                badgeShowCount = badgeShowCount,
                badgeScale = badgeScale,
                locked = settings.desktopLocked,
                dragController = dragController,
                onRename = { viewModel.renameFolder(openFolder.id, it, profile) },
                onSetIcon = { viewModel.setFolderIcon(openFolder.id, it, profile) },
                showName = settings.showHomeFolderNames,
                columns = settings.folderColumns,
                style = settings.folderStyle(),
                onAppClick = launchApp,
                onRenameApp = { renameTarget = it },
                onShortcutClick = viewModel::launchShortcut,
                onEditShortcut = { editingShortcut = it },
                onRemoveFromFolder = { viewModel.removeFromFolder(it.rowId, openFolder.id, profile) },
                onPinShortcut = { viewModel.pinShortcut(it, profile) },
                onReorder = { app, before -> viewModel.reorderInFolder(openFolder.id, app.rowId, before?.rowId, profile) },
                onDropOnHome = { child, page, cx, cy ->
                    val tile = uiState.entries.find { it.page == page && it.cellX == cx && it.cellY == cy }?.folderDropTargetId
                    if (tile != null) viewModel.dropOnTile(child.rowId, openFolder.id, tile, HomeItemEntity.HOME, defaultFolderName, profile)
                    else viewModel.moveOutOfFolder(child.rowId, openFolder.id, page, cx, cy, defaultFolderName, profile)
                },
                onDropOnDock = { child, target ->
                    when {
                        child is FolderChild.Shortcut -> widgetScope.launch { dropShortcutOnDock(child.rowId, openFolder.id, target) }
                        target is DockTarget.Onto -> drawn.dockEntries.getOrNull(target.index)?.let {
                            viewModel.dropOnTile(child.rowId, openFolder.id, it.rowId, HomeItemEntity.DOCK, defaultFolderName, profile)
                        }
                        target is DockTarget.Between -> viewModel.moveFolderAppToDock(child.rowId, openFolder.id, target.index, drawn.drawnDockIds, profile)
                    }
                },
                onDropOnRemove = { child ->
                    if (child is FolderChild.App) viewModel.removeFromFolderEntirely(child.rowId, openFolder.id, profile)
                    else viewModel.removeFolderShortcut(child.rowId, openFolder.id, profile)
                },
                // Whatever the drop was, a drag that left the card closed the folder.
                onDragOutEnd = { openFolderId = null },
                onDelete = {
                    viewModel.deleteFolder(openFolder.id, profile)
                    openFolderId = null
                },
                placedKeys = uiState.placedKeys,
                candidates = remember(uiState.apps, openFolder) { folderCandidates(uiState.apps, openFolder) },
                onAddApps = { viewModel.addAppsToFolder(openFolder.id, it, profile) },
                onSortByName = { viewModel.sortFolderByName(openFolder.id, profile) },
                // The card would cover the picker: close it first.
                onWidgets = if (settings.desktopLocked) null else ({ app ->
                    openFolderId = null
                    widgetPickerPackage = app.packageName
                    showWidgetPicker = true
                }),
                onDismiss = { openFolderId = null },
                // An icon that was not laid out when it was tapped gives no place: the card is then centred.
                centered = settings.centerHomeFolders,
                anchorBounds = openFolderBounds?.takeUnless { it.isEmpty },
            )
        }

        val liftedPageId = dragController.draggedShortcutId
        if (liftedPageId != null && dragController.moving) {
            val fromGrid = dragController.source == DragSource.Home
            val fromDock = dragController.source == DragSource.Dock
            val page = drawn.shortcutByRow(liftedPageId)
            if (page != null) {
                val iconSize = dragController.shortcutIconSize
                val width = if (fromGrid) with(LocalDensity.current) { (homeWidthPx / settings.homeColumns.coerceAtLeast(1)).toDp() } else iconSize
                Box(
                    modifier = Modifier.offset {
                        val at = dragController.rootPosition - homeOrigin
                        IntOffset((at.x - width.toPx() / 2f).roundToInt(), (at.y - iconSize.toPx() / 2f).roundToInt())
                    }.width(width)
                        .graphicsLayer { scaleLiftedHomeIcon(iconSize.toPx() / 2f) }
                        // Fade the tile inside the scale so the opacity layer cannot clip the larger copy.
                        .alpha(LIFTED_HOME_ALPHA),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val ink = if (fromDock) dockInk else gridInk
                    val showName = fromGrid && settings.showHomeLabels || fromDock && settings.showDockLabels
                    WallpaperLabels(ink, auto) { ShortcutIconContent(page, showName, ink, iconSize, if (fromDock) 1 else null) }
                }
            }
        }

        // Drop-to-remove zone: a "Poista" pill at the top during any removable home drag (an app, or a
        // pinned shortcut via [localDragging]); dropping an icon on it removes it from home. Turns red
        // while the dragged icon is over it. Publishes its bounds for the drag's hit-test.
        // derivedStateOf: reading the finger position directly here recomposed the whole home screen
        // (status bar, workspace, dock) on every pointer frame of every drag.
        val overRemove by remember(dragController) {
            derivedStateOf { dragController.isOverRemove(dragController.rootPosition) }
        }
        val removableIncoming = (dragController.draggedApp != null || dragController.draggedShortcutId != null) &&
            dragController.isIncomingFrom(DragSource.Home, DragSource.Dock, DragSource.Folder)
        if (removableIncoming || dragController.localDragging) {
            Surface(
                color = if (overRemove) Color(0xFFD32F2F) else Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    // Clear the themed status bar (when shown) so the "remove" pill doesn't overlap it.
                    .padding(top = if (settings.showStatusBar) 44.dp else 16.dp)
                    .onGloballyPositioned { dragController.removeBounds = it.boundsInRoot() },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        painter = painterResource(LauncherIcons.Close),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.drag_remove),
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
        }
        // Not-default reminder card: shown until ARK-Launcher is the default home or the user says
        // "Not now" (Settings keeps the set-as-default row) — but never under the full first-run
        // intro, which has its own set-as-default step, nor over an open folder's card.
        if (showDefaultReminder(uiState.loaded, isDefaultLauncher, showOnboarding, settings.defaultReminderDismissed, openFolderId != null)) {
            DefaultLauncherReminder(
                onSetDefault = {
                    runCatching { setDefaultLauncher.launch(DefaultLauncher.requestIntent(context)) }
                },
                onNotNow = viewModel::dismissDefaultReminder,
                modifier = Modifier
                    .align(Alignment.Center)
                    .statusBarsPadding()
                    .padding(horizontal = 28.dp),
            )
        }

        // The floating dragged icon is drawn by LauncherShell (above the workspace, dock and the app
        // drawer), so it can travel across all three surfaces.

        // First-run intro on top of everything (fresh installs only, once).
        if (showOnboarding) {
            OnboardingFlow(
                onFinish = { viewModel.finishOnboarding() },
                onContactsGranted = { viewModel.onContactsPermissionGranted() },
                onPhoneGranted = { viewModel.onPhonePermissionGranted() },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    val menu = menuTarget
    if (menu != null) {
        // What the menu removes or pins is asked for this screen's profile. The same app can be on another
        // profile's home screen too, and a switch between the tap and the removal's own look at the profile
        // took the icon from the other one.
        HomeAppMenu(
            app = menu.app,
            anchor = menu.anchor,
            // Flip the popup above the icon when it's in the lower half (e.g. dock or a bottom-row
            // icon), so it never runs off the bottom of the screen. Decided where the anchor is built.
            preferAbove = menu.preferAbove,
            inDock = menu.source == DragSource.Dock,
            locked = settings.desktopLocked,
            // Opened at the lift, under the still-held finger (issue #12).
            held = dragController.isDragging,
            onRename = { renameTarget = menu.app },
            onRemove = {
                if (menu.source == DragSource.Dock) viewModel.removeFromDock(menu.app, profile)
                else viewModel.removeFromHome(menu.app, profile)
            },
            onPinShortcut = { item -> viewModel.pinShortcut(item, profile) },
            onWidgets = {
                widgetPickerPackage = menu.app.packageName
                showWidgetPicker = true
            },
            onDismiss = { menuTarget = null },
        )
    }

    homeOptions?.let { (anchor, above) ->
        IconMenuPopup(
            anchor = anchor,
            preferAbove = above,
            items = buildList {
                val lock = IconMenuItem(LauncherIcons.Lock,
                    stringResource(if (settings.desktopLocked) R.string.home_options_unlock else R.string.home_options_lock)) {
                    viewModel.setDesktopLocked(!settings.desktopLocked, profile)
                }
                if (settings.desktopLocked) add(lock)
                addAll(homeWidgetAndProfileOptions(settings.desktopLocked, profiles.size, onWidgets = {
                    widgetPickerPackage = null
                    showWidgetPicker = true
                }, onProfiles = { profileMenu = true }))
                add(IconMenuItem(R.drawable.ic_home_settings, stringResource(R.string.home_options_settings)) {
                    onOpenSettings()
                })
                if (!settings.desktopLocked) add(lock)
                add(IconMenuItem(R.drawable.ic_wallpaper, stringResource(R.string.home_options_wallpaper)) {
                    runCatching {
                        context.startActivity(
                            Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), null)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                })
                // Pages: the menu was opened on the page the pager is showing.
                val page = dragController.currentPage.coerceIn(0, uiState.pageCount - 1)
                fun showInsertedPage(at: Int) = when {
                    at >= 0 -> { pageRequests.tryEmit(at); Unit }
                    at == PAGE_NOT_SHOWN -> Unit
                    at == PAGE_FAILED -> widgetMessage(R.string.home_options_page_failed)
                    else -> widgetMessage(R.string.home_options_page_limit)
                }
                if (!settings.desktopLocked) {
                    add(IconMenuItem(R.drawable.ic_page_add_left, stringResource(R.string.home_options_page_left)) {
                        widgetScope.launch { showInsertedPage(viewModel.insertPage(page, profile)) }
                    })
                    add(IconMenuItem(R.drawable.ic_page_add_right, stringResource(R.string.home_options_page_right)) {
                        widgetScope.launch { showInsertedPage(viewModel.insertPage(page + 1, profile)) }
                    })
                }
                if (page != uiState.homePage) {
                    add(IconMenuItem(R.drawable.ic_home_page, stringResource(R.string.home_options_set_home)) {
                        val change = viewModel.setHomePage(page, profile)
                        widgetScope.launch {
                            if (change.await() == PAGE_FAILED) widgetMessage(R.string.home_options_page_failed)
                        }
                    })
                }
                // Offered for a page that shows nothing, by the state this menu is drawn from. A row can still be
                // stored there (a disabled app, a shortcut its app dropped, a widget without a provider); such
                // leftovers are purged when the user removes the page, or the page could never be removed.
                if (!settings.desktopLocked && uiState.pageCount > 1 && uiState.entries.none { it.page == page }) {
                    add(IconMenuItem(LauncherIcons.Delete, stringResource(R.string.home_options_page_remove)) {
                        widgetScope.launch {
                            when (val target = viewModel.removeEmptyPage(page, profile)) {
                                null -> widgetMessage(R.string.home_options_page_not_empty)
                                PAGE_NOT_SHOWN -> Unit
                                PAGE_FAILED -> widgetMessage(R.string.home_options_page_failed)
                                else -> pageRequests.tryEmit(target)
                            }
                        }
                    })
                }
            },
            onDismiss = { homeOptions = null },
        )
    }

    val placement = switchPlacement
    if (placement != null || profileMenu) {
        fun dismissProfiles() {
            profileMenu = false
            switchPlacement = null
        }
        if (profiles.size < 2 || (placement != null && settings.desktopLocked)) {
            LaunchedEffect(Unit) { dismissProfiles() }
        } else ProfileChoices(profiles, profile, adding = placement != null, onPick = { target ->
            dismissProfiles()
            if (placement == null) viewModel.switchFromHome(profile, target) else {
                addWidget(WidgetChoice.Builtin(HomeItemEntity.profileSwitchType(target)), placement)
            }
        }, onManage = { dismissProfiles(); onManageProfiles() }, onDismiss = ::dismissProfiles)
    }

    if (showWidgetPicker) {
        CompositionLocalProvider(LocalTonalWidgets provides settings.widgetTonalBackground) {
        WidgetPickerScreen(
            dragController = widgetDrag,
            columns = settings.homeColumns,
            rows = settings.homeRows,
            onPick = { choice, sx, sy ->
                val target = widgetDrag.findSpace?.invoke(sx, sy)
                if (target == null) widgetMessage(R.string.widget_no_space) else addWidget(choice, target)
            },
            onDismiss = { widgetDrag.cancel(); showWidgetPicker = false; widgetPickerPackage = null },
            modifier = Modifier.fillMaxSize(),
            onlyPackage = widgetPickerPackage,
            offerProfileSwitch = profiles.size >= 2,
        )
        }
    }

    renameTarget?.let { app ->
        val allApps by viewModel.allApps.collectAsStateWithLifecycle()
        EditAppDialog(
            app = app,
            onSave = { name, icon -> viewModel.editApp(app, name, icon) },
            onReset = { viewModel.resetApp(app) },
            onDismiss = { renameTarget = null },
            // "Swipe up opens": the app chosen for this icon (home grid or dock), picked from every other
            // app and saved at once, like a folder's icon.
            swipeUp = SwipeUpChoice(
                target = uiState.swipeUpTargets[app.key],
                apps = allApps,
                onPick = { viewModel.setSwipeUpApp(app, it) },
            ),
            swipeDown = SwipeUpChoice(
                target = uiState.swipeDownTargets[app.key],
                apps = allApps,
                onPick = { viewModel.setSwipeDownApp(app, it) },
            ),
        )
    }

    // The icon editor of a pinned shortcut (issue #23): the icon the app pinned it with is the original.
    editingShortcut?.let { shortcut ->
        EditIconDialog(
            label = shortcut.label,
            icon = shortcut.customIcon,
            original = { size ->
                val pinned = shortcut.icon
                if (pinned != null) Image(bitmap = pinned, contentDescription = null, modifier = Modifier.size(size)) else Box(Modifier.size(size))
            },
            onSave = { name, icon -> viewModel.editShortcut(shortcut, icon, name, profile) },
            onReset = { viewModel.editShortcut(shortcut, null, "", profile) },
            onDismiss = { editingShortcut = null },
        )
    }

    }
}

/**
 * Root-level home swipe-up/down detector — the Pixel-style fix for "the drawer swipe only catches on
 * empty space". Applied to HomeScreen's root Box and run in [PointerEventPass.Initial] (parent before
 * children), so it sees movement *before* the icons, folders, shortcuts, dock and the HorizontalPager.
 *
 * It does NOT consume the DOWN and only consumes once the gesture is clearly vertical past the touch
 * slop — so taps, long-presses and horizontal page swipes pass through untouched, while a flick up
 * from anywhere on the home surface reliably "catches" and drives the drawer (the root cause of the
 * old bug: the detector lived on the page background, so icons/dock won the gesture first).
 *
 * - Swipe up (with [swipeUpForDrawer]) → finger-following drawer via [onDrawerDrag] / [onDrawerSettle];
 *   from a home folder icon with [folderSwipeOpensFirstApp] → [onFolderSwipeUp] with the folder's id
 *   instead (issue #17, opt-in; see [swipeUpTarget]), the rest of the gesture swallowed like the shade's;
 *   from a home or dock app icon with a "Swipe up opens" choice ([appSwipeUpTargets]) → [onAppSwipeUp]
 *   with that app, swallowed the same way.
 * - Swipe down (with [swipeDownForNotifications]) → [onOpenNotifications] (one-shot); one that starts on
 *   an app icon with a "Swipe down opens" choice ([appSwipeDownTargets]) → [onAppSwipeDown] instead.
 * - A swipe from an icon with a swipe action of its own (either choice, a folder's first app) fires only
 *   past [iconSwipeSlop] (the "Icon swipe distance" setting); until then the gesture stays undecided.
 * - A real long-press drag — an app/dock item ([HomeDragController.isDragging]) or a folder/shortcut
 *   ([HomeDragController.localGestureActive] / [HomeDragController.localDragging]) — is never stolen;
 *   the detector bails out so the drag owns the gesture.
 * - A touch that starts in the system's bottom gesture zone ([bottomGestureZonePx], gesture navigation's
 *   mandatory inset) is the system's swipe up and is left alone ([startsInBottomGestureZone]); a drawer
 *   drag the system takes over (ACTION_CANCEL = an already-consumed release) → [onDrawerCancel], never a
 *   settle by the fling's velocity, which flung the drawer open underneath the recent apps.
 * - From the dock the drawer (and the shade) take only a clear vertical flick ([dockSwipeSlop],
 *   [dockSwipeIsVertical]); the dock's tap, hold and sideways reorder keep everything else.
 *
 * The velocity tracker is fed the UP position *before* `calculateVelocity()` so a fast flick reports
 * its true release speed (the old detector computed velocity without the final sample, which made fast
 * flicks under-settle and snap shut).
 */
/** The least a finger must travel vertically from the dock before the drawer takes the gesture: more than
 *  a drift during a long-press, less than a deliberate flick. */
internal val DOCK_SWIPE_MIN_TRAVEL = 20.dp

/** The vertical slop for a swipe that starts on the dock: twice home's [touchSlop], at least
 *  [DOCK_SWIPE_MIN_TRAVEL] ([minTravelPx]). */
internal fun dockSwipeSlop(touchSlop: Float, minTravelPx: Float): Float = maxOf(2f * touchSlop, minTravelPx)

/** A gesture from the dock counts as the drawer's (or the shade's) only once it is clearly vertical: past
 *  [slop] and at least twice as far up or down as sideways. A sideways pull is the dock's own. */
internal fun dockSwipeIsVertical(dx: Float, dy: Float, slop: Float): Boolean = abs(dy) > slop && abs(dy) > 2f * abs(dx)

/** The vertical travel a swipe from an icon with a swipe action of its own needs: [touchSlop] times the
 *  "Icon swipe distance" setting ([distance]), never under the slop that applies there anyway
 *  ([baseSlop], longer on the dock). */
internal fun iconSwipeSlop(baseSlop: Float, touchSlop: Float, distance: Float): Float = maxOf(baseSlop, touchSlop * distance)

@Composable
internal fun Modifier.pixelHomeSwipe(
    swipeUpForDrawer: Boolean,
    swipeDownForNotifications: Boolean,
    dragController: HomeDragController,
    onDrawerDrag: (Float) -> Unit,
    onDrawerSettle: (Float) -> Unit,
    onOpenNotifications: () -> Unit,
    leftEdgeEnabled: Boolean = false,
    atLeftEdge: () -> Boolean = { false },
    onLeftEdgeAction: () -> Unit = {},
    folderSwipeOpensFirstApp: Boolean = false,
    onFolderSwipeUp: (Long) -> Unit = {},
    /** "Swipe up opens": by the key of the app icon swiped (home grid or dock), the app it opens. */
    appSwipeUpTargets: Map<String, AppItem> = emptyMap(),
    onAppSwipeUp: (AppItem) -> Unit = {},
    /** "Swipe down opens": the same for a swipe down, taken before the notification shade. */
    appSwipeDownTargets: Map<String, AppItem> = emptyMap(),
    onAppSwipeDown: (AppItem) -> Unit = {},
    /** "Icon swipe distance": the multiple of the touch slop a swipe from an icon with its own action needs. */
    iconSwipeDistance: Float = 1f,
    bottomGestureZonePx: Float = 0f,
    onDrawerCancel: () -> Unit = {},
): Modifier {
    val latestOnDrawerDrag by rememberUpdatedState(onDrawerDrag)
    val latestOnDrawerSettle by rememberUpdatedState(onDrawerSettle)
    val latestOnDrawerCancel by rememberUpdatedState(onDrawerCancel)
    val latestBottomGestureZonePx by rememberUpdatedState(bottomGestureZonePx)
    val latestOnOpenNotifications by rememberUpdatedState(onOpenNotifications)
    val latestOnLeftEdgeAction by rememberUpdatedState(onLeftEdgeAction)
    val latestOnFolderSwipeUp by rememberUpdatedState(onFolderSwipeUp)
    // Read when a swipe fires, not a detector key: the choices change with every Edit and a package
    // event, and a restarted detector would cancel the holds in progress.
    val latestAppSwipeUpTargets by rememberUpdatedState(appSwipeUpTargets)
    val latestOnAppSwipeUp by rememberUpdatedState(onAppSwipeUp)
    val latestAppSwipeDownTargets by rememberUpdatedState(appSwipeDownTargets)
    val latestOnAppSwipeDown by rememberUpdatedState(onAppSwipeDown)
    val latestIconSwipeDistance by rememberUpdatedState(iconSwipeDistance)

    return pointerInput(swipeUpForDrawer, swipeDownForNotifications, leftEdgeEnabled, folderSwipeOpensFirstApp, dragController) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            // A touch that starts inside a scrollable collection widget (e.g. WhatsApp's chat list)
            // belongs to that widget's own list — bail without consuming so the scroll falls through to
            // the embedded AppWidgetHostView instead of the swipe-up stealing the vertical drag.
            if (dragController.isOverScrollableWidget(down.position)) return@awaitEachGesture
            // A touch from the system's bottom gesture zone is the system's swipe up: leave it alone.
            if (startsInBottomGestureZone(down.position.y, size.height, latestBottomGestureZonePx)) return@awaitEachGesture
            // A touch that starts on the dock belongs to the dock's own gestures first (tap / long-press
            // for the shortcut popup / drag to reorder or onto home): a clear, fast flick up still opens
            // the drawer from the dock as on a Pixel (an owner decision for 1.0.0), but only past a
            // longer, steeper travel ([dockSwipeSlop], [dockSwipeIsVertical]) than elsewhere on home —
            // the small upward drift during a dock long-press that once cancelled the popup and
            // half-opened the drawer (the "2/10 on Samsung" flakiness) stays well under it, and a hold
            // that completes first lifts the icon, which this detector never steals.
            val fromDock = dragController.isOverDock(down.position)
            val verticalSlop = if (fromDock) dockSwipeSlop(touchSlop, DOCK_SWIPE_MIN_TRAVEL.toPx()) else touchSlop
            val velocityTracker = VelocityTracker()
            velocityTracker.addPosition(down.uptimeMillis, down.position)
            // 0 = undecided, 1 = drawer up-drag, 2 = left-edge action (right-drag on page 0),
            // 3 = notification shade opened (swallow the rest of the gesture so it can't reach the pager)
            var mode = 0
            var lastY = down.position.y
            var settled = false
            // The icon THIS finger went down on (an app's key, a folder's id), read on the first event
            // after the DOWN — the tiles register it in the DOWN's Main pass, after this Initial-pass
            // detector saw the DOWN — and remembered: a tile lets its press go when the finger leaves
            // its bounds, which a flick from the top edge of a dock tile does before the dock's longer
            // slop is crossed, and the pairing goes with the press.
            var iconKnown = false
            var pressedApp: String? = null
            var pressedFolder: Long? = null

            // A drawer drag that ends any other way than a finger-up (a lift by another finger, the
            // pointer vanishing, the gesture cancelled) must still settle, or the drawer stayed frozen
            // half-open until Back or HOME.
            try { while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                if (!iconKnown) {
                    iconKnown = true
                    pressedApp = dragController.pressedApp(down.id.value)
                    pressedFolder = dragController.pressedFolder(down.id.value)
                }

                // A completed hold owns the pointer through release, including a hold that opened only a menu.
                if (dragController.isDragging ||
                    dragController.localGestureActive || dragController.homeMenuHeld ||
                    dragController.localDragging
                ) {
                    break
                }

                if (!change.pressed) {
                    // ACTION_CANCEL (the system's gesture taking the pointer over) arrives as a release
                    // that is ALREADY consumed in this pass; nothing upstream consumes a real one here.
                    // A drawer drag closes again instead of settling by its velocity; a left-edge drag
                    // does not commit.
                    if (change.isConsumed) {
                        if (mode == 1) {
                            settled = true
                            latestOnDrawerCancel()
                        }
                        break
                    }
                    if (mode == 1) {
                        val finalDy = change.position.y - lastY
                        if (finalDy != 0f) latestOnDrawerDrag(finalDy)
                        settled = true
                        latestOnDrawerSettle(velocityTracker.calculateVelocity().y)
                    } else if (mode == 2) {
                        // Left-edge action: commit only when dragged far enough right (a short drag
                        // cancels, so the gesture can be aborted by releasing early).
                        if (change.position.x - down.position.x > size.width * 0.25f) latestOnLeftEdgeAction()
                    }
                    break
                }

                val dx = change.position.x - down.position.x
                val dy = change.position.y - down.position.y

                if (mode == 0) {
                    // The app chosen for the icon under THIS finger (home grid or dock) in the direction
                    // the finger is going, if any; and what a swipe up from here drives.
                    val appChoice = pressedApp?.let { (if (dy < 0f) latestAppSwipeUpTargets else latestAppSwipeDownTargets)[it] }
                    val upTarget = swipeUpTarget(pressedFolder != null, folderSwipeOpensFirstApp, swipeUpForDrawer, dy < 0f && appChoice != null)
                    // An icon's own swipe action waits for the longer travel of the setting; the gesture
                    // stays undecided until then (never the drawer or the shade in between).
                    val iconAction = if (dy < 0f) upTarget == SwipeUpTarget.APP_CHOICE || upTarget == SwipeUpTarget.FOLDER_APP else appChoice != null
                    val slop = if (iconAction) iconSwipeSlop(verticalSlop, touchSlop, latestIconSwipeDistance) else verticalSlop
                    when {
                        (if (fromDock) dockSwipeIsVertical(dx, dy, slop) else abs(dy) > slop && abs(dy) > abs(dx)) -> when {
                            dy < 0f -> {
                                when (upTarget) {
                                    SwipeUpTarget.APP_CHOICE -> {
                                        // The chosen app opens once; the rest of the gesture is swallowed
                                        // (mode 3) so neither the pager nor the icon sees it.
                                        mode = 3
                                        change.consume()
                                        latestOnAppSwipeUp(appChoice!!)
                                    }
                                    SwipeUpTarget.FOLDER_APP -> {
                                        // The folder's first app opens once; the rest of the gesture is
                                        // swallowed (mode 3) so neither the pager nor the folder sees it.
                                        mode = 3
                                        change.consume()
                                        latestOnFolderSwipeUp(pressedFolder!!)
                                    }
                                    SwipeUpTarget.DRAWER -> {
                                        mode = 1
                                        change.consume()
                                        latestOnDrawerDrag(dy) // jump to the finger, including the slop moved
                                        lastY = change.position.y
                                    }
                                    SwipeUpTarget.NONE -> break
                                }
                            }
                            dy > 0f && appChoice != null -> {
                                // The app chosen for a swipe down on this icon opens once, in place of
                                // the shade; the rest of the gesture is swallowed (mode 3).
                                mode = 3
                                change.consume()
                                latestOnAppSwipeDown(appChoice)
                            }
                            dy > 0f && swipeDownForNotifications -> {
                                // Open the shade, then keep consuming the rest of the gesture (mode 3)
                                // until the finger lifts. Without this, the finger's continued sideways
                                // drift after the shade opens leaks to the HorizontalPager, which nudges
                                // a page and snaps back — the intermittent "little jump sideways".
                                mode = 3
                                change.consume()
                                latestOnOpenNotifications()
                            }
                            else -> {
                                break
                            }
                        }
                        // Horizontal gesture.
                        abs(dx) > touchSlop && abs(dx) >= abs(dy) -> {
                            if (fromDock) {
                                // Sideways on the dock is the dock's own (a reorder after a hold); never the edge action.
                                break
                            } else if (leftEdgeEnabled && dx > 0f && atLeftEdge()) {
                                // Right-drag on the leftmost page → the configurable left-edge action.
                                // Consume so the pager doesn't overscroll; commit on release past slop.
                                mode = 2
                                change.consume()
                            } else {
                                // Other horizontal → don't consume; leave it to the HorizontalPager.
                                break
                            }
                        }
                    }
                    // While an icon's own action waits for its longer travel, something below may take
                    // the gesture meanwhile (the pager, on a diagonal pull): its consumption shows in the
                    // Final pass of this same event, and the gesture is then no longer the icon's.
                    // Not on the dock: no pager is under it, and its tiles' own press handling is not a taker.
                    if (mode == 0 && iconAction && !fromDock) {
                        val seen = awaitPointerEvent(PointerEventPass.Final)
                        if (seen.changes.firstOrNull { it.id == down.id }?.isConsumed == true) break
                    }
                } else if (mode == 1) {
                    change.consume()
                    latestOnDrawerDrag(change.position.y - lastY)
                    lastY = change.position.y
                } else {
                    // mode == 2 (left-edge drag) or mode == 3 (shade opened): keep consuming so the
                    // pager never grabs the rest of the gesture.
                    change.consume()
                }
            } } finally {
                if (mode == 1 && !settled) latestOnDrawerSettle(0f)
            }
        }
    }
}

/** In-flight widget bind/configure state. [restoreRowId] non-null = re-binding a restored placeholder
 *  row (from a backup) rather than adding a new widget. */
internal data class PendingWidgetBind(
    val appWidgetId: Int,
    val provider: AppWidgetProviderInfo,
    val restoreRowId: Long?,
    val placement: WidgetPlacement? = null,
    /** The home profile the widget was chosen on, or whose placeholder is being set up again: the only one it
     *  is stored for when the system's dialogs are done. */
    val profile: Long,
)

/** Bundles [PendingWidgetBind] into saved instance state so an in-flight bind survives process death
 *  while the system bind dialog or the widget's configuration activity is in the foreground. */
internal val PendingWidgetBindSaver = Saver<PendingWidgetBind?, android.os.Bundle>(
    save = { p ->
        p?.let {
            android.os.Bundle().apply {
                putInt("id", it.appWidgetId)
                putParcelable("provider", it.provider)
                putLong("row", it.restoreRowId ?: -1L)
                putLong("profile", it.profile)
                it.placement?.let { p ->
                    putIntArray("placement", intArrayOf(p.page, p.cellX, p.cellY, p.spanX, p.spanY))
                }
            }
        }
    },
    restore = { b ->
        @Suppress("DEPRECATION")
        val provider = b.getParcelable<AppWidgetProviderInfo>("provider")
        provider?.let {
            PendingWidgetBind(b.getInt("id"), it, b.getLong("row").takeIf { row -> row >= 0 },
                b.getIntArray("placement")?.takeIf { p -> p.size == 5 }?.let { p ->
                    WidgetPlacement(p[0], p[1], p[2], p[3], p[4])
                },
                // A bind saved by a version that had one home screen is the first profile's.
                b.getLong("profile", HomeProfile.FIRST_ID))
        }
    },
)

/** The long-pressed app and where its menu should anchor (which surface it came from). */
private data class AppMenuTarget(
    val app: AppItem,
    val anchor: IntOffset,
    val source: DragSource,
    val preferAbove: Boolean,
)

/** The long-press menu is [HomeAppMenu], the shared [org.arkikeskus.launcher.ui.AppActionPopup] (core/ui). */

/** The card on the home screen while ARK-Launcher is not the default home app. */
@Composable
internal fun DefaultLauncherReminder(
    onSetDefault: () -> Unit,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(28.dp),
        shadowElevation = 8.dp,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.onboarding_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.onboarding_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            Button(onClick = onSetDefault) {
                Text(stringResource(R.string.onboarding_set_default))
            }
            // Issue #6: the card covered the middle of home with no way to close it.
            TextButton(onClick = onNotNow) {
                Text(stringResource(R.string.default_reminder_not_now))
            }
        }
    }
}

/**
 * Whether the set-as-default card shows: only once the home state has [loaded] (until then the
 * stored "dismissed" still reads its default, and a dismissed card flashed at every cold start), while
 * ARK-Launcher is not the default home, the first-run intro is not up, and the user has not said
 * "Not now" — and not while a folder is open ([folderOpen]): its card sits at the screen's centre too,
 * and the reminder, composed later, drew over it and took its taps.
 */
internal fun showDefaultReminder(
    loaded: Boolean, isDefault: Boolean, showOnboarding: Boolean, dismissed: Boolean, folderOpen: Boolean,
): Boolean = loaded && !isDefault && !showOnboarding && !dismissed && !folderOpen
