package org.arkikeskus.launcher.feature.appdrawer

import android.view.View
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTonalElevationEnabled
import androidx.compose.material3.MaterialTheme
import org.arkikeskus.launcher.ui.component.DrawerWallpaperPicture
import org.arkikeskus.launcher.data.DrawerWallpaper
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.Ref
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import org.arkikeskus.launcher.ui.component.AppLabel
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.IconEpochs
import org.arkikeskus.launcher.ui.component.LocalIconEpochs
import org.arkikeskus.launcher.model.CustomIcon
import org.arkikeskus.launcher.model.SearchResult
import org.arkikeskus.launcher.model.drawerSurface
import org.arkikeskus.launcher.ui.AnchoredPopupCard
import org.arkikeskus.launcher.ui.FOLDER_CARD_WIDTH
import org.arkikeskus.launcher.ui.AppActionPopup
import org.arkikeskus.launcher.ui.IconMenuItem
import org.arkikeskus.launcher.ui.IconMenuPopup
import org.arkikeskus.launcher.ui.AppActions
import org.arkikeskus.launcher.ui.AppShortcuts
import org.arkikeskus.launcher.ui.DockTarget
import org.arkikeskus.launcher.ui.DragSource
import org.arkikeskus.launcher.ui.DraggedDrawerFolder
import org.arkikeskus.launcher.ui.DismissWhenDragMoves
import org.arkikeskus.launcher.ui.EditAppDialog
import org.arkikeskus.launcher.ui.FolderIconButton
import org.arkikeskus.launcher.ui.HomeDragController
import org.arkikeskus.launcher.ui.IconPress
import org.arkikeskus.launcher.ui.awaitHoldRelease
import org.arkikeskus.launcher.ui.LauncherIcons
import org.arkikeskus.launcher.ui.LocalAppLaunchSources
import org.arkikeskus.launcher.ui.LongPressDelay
import org.arkikeskus.launcher.ui.PopupAction
import org.arkikeskus.launcher.ui.R as UiR
import org.arkikeskus.launcher.ui.FolderPlate
import org.arkikeskus.launcher.ui.component.AppIcon
import org.arkikeskus.launcher.ui.component.PickedIcon
import org.arkikeskus.launcher.ui.component.ContactAvatar
import org.arkikeskus.launcher.ui.component.appRowHeightPx
import org.arkikeskus.launcher.ui.component.iconSizeForCell
import org.arkikeskus.launcher.ui.component.labelFontFactor
import org.arkikeskus.launcher.ui.scrollThumb
import org.arkikeskus.launcher.ui.wholeRows
import org.arkikeskus.launcher.ui.component.LocalAppLabelLines
import org.arkikeskus.launcher.ui.component.LocalAppLabelScale
import org.arkikeskus.launcher.ui.component.LocalIconScale
import org.arkikeskus.launcher.ui.AddAppsDialog
import org.arkikeskus.launcher.ui.component.LocalIconPack
import org.arkikeskus.launcher.ui.component.LocalIconShape
import org.arkikeskus.launcher.ui.component.LocalThemeAllIcons
import org.arkikeskus.launcher.ui.component.LocalThemedIcons
import org.arkikeskus.launcher.ui.component.NotificationBadge
import org.arkikeskus.launcher.ui.expressive.ExpressiveActionRow
import org.arkikeskus.launcher.ui.expressive.ExpressiveCard
import org.arkikeskus.launcher.ui.expressive.ExpressiveSectionTitle
import org.arkikeskus.launcher.ui.expressive.ExpressiveTheme
import org.arkikeskus.launcher.ui.expressive.LocalExpressivePalette
import org.arkikeskus.launcher.ui.rememberHomeDragController
import org.arkikeskus.launcher.ui.expressive.PillShape

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDrawerScreen(
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onDrawerDrag: (Float) -> Unit = {},
    onDrawerSettle: (Float) -> Unit = {},
    dragController: HomeDragController = rememberHomeDragController(),
    onDragOutStart: () -> Unit = {},
    homeSignals: Flow<Boolean> = emptyFlow(),
    drawerOpen: Boolean = true,
    settledOpen: Boolean = drawerOpen,
    /** The luminance of what shows through a see-through drawer (the wallpaper under the shell's dim, 0 = dark or
     *  unknown): with the drawer's own opacity it decides whether the drawer's text is dark or light. */
    behindLuminance: Float = 0f,
    /** The popup's Widgets row: the home screen shows the app's widgets (the drawer closes first). */
    onShowWidgets: ((AppItem) -> Unit)? = null,
    shownHomeProfile: Long? = null,
    shownDockIds: List<Long>? = null,
    viewModel: AppDrawerViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel, shownHomeProfile, shownDockIds) {
        shownHomeProfile?.let { viewModel.setDrawnDock(it, shownDockIds) }
    }
    val profileMatches = shownHomeProfile == null || uiState.homeProfileId == shownHomeProfile
    val canInteract = drawerOpen && profileMatches
    val context = LocalContext.current
    val defaultFolderName = stringResource(UiR.string.folder_default_name)
    // What the ViewModel could not do for the user (e.g. the home screen is full), shown once each.
    LaunchedEffect(viewModel) {
        viewModel.notices.collect { notice ->
            android.widget.Toast.makeText(context, notice.message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    // What the drawer has open (an app's menu, a folder's card, a folder's editor with the questions it asks) is
    // remembered WITH the home profile whose drawer it was opened on ([OpenedOn]): it is drawn only from a state of
    // that profile, and closed when another profile comes on. An app or a folder's id alone does not say whose it
    // is: a profile made as a copy has folders with the same ids, and an editor left open over a switch that was
    // waiting showed the copy's folder, with the question "Delete?" the user had been asked about the other one.
    // The profile is the one drawn when the thing is opened, also for a handler a gesture kept from an earlier
    // composition.
    val drawnProfile by rememberUpdatedState(uiState.homeProfileId)
    var menuTarget by remember { mutableStateOf<OpenedOn<Pair<AppItem, Rect>>?>(null) }
    // A tapped app opens with a zoom from its icon (AppLaunchSources).
    val launchSources = LocalAppLaunchSources.current
    // An icon's menu opens as the icon lifts; pulling the icon on closes it (issue #12).
    DismissWhenDragMoves(dragController) { menuTarget = null }
    var renameTarget by remember(uiState.homeProfileId, shownHomeProfile) { mutableStateOf<AppItem?>(null) }
    // A tapped folder shows its apps in a card by the tile (id + the tile's root bounds); a
    // long-pressed one opens its editor. Two surfaces, so a tap can never change the folder.
    var folderCard by remember { mutableStateOf<OpenedOn<Pair<Long, Rect>>?>(null) }
    var editFolder by remember { mutableStateOf<OpenedOn<Long>?>(null) }
    LaunchedEffect(uiState.homeProfileId) {
        val now = uiState.homeProfileId
        if (menuTarget?.profile != now) menuTarget = null
        if (folderCard?.profile != now) folderCard = null
        if (editFolder?.profile != now) editFolder = null
    }
    val windowHeightPx = LocalWindowInfo.current.containerSize.height
    // The drawer fills the window and shows its own picture's centre at the window's aspect: that part's lightness.
    val windowAspect = LocalWindowInfo.current.containerSize.let { if (it.height > 0) it.width.toFloat() / it.height else 0f }
    val focusManager = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val searchFocus = remember { FocusRequester() }
    // A drag that settles back open and a resume belong to the same opening. Do not undo Back.
    var handled by remember { mutableStateOf(false) }
    val ready = settledOpen && canInteract && uiState.settingsReady
    LaunchedEffect(drawerOpen, ready) {
        if (!drawerOpen) handled = false
        if (ready && !handled) {
            handled = true
            if (uiState.drawerKeyboard && uiState.showSearch && !dragController.isIncomingFrom(DragSource.Drawer)) {
                if (searchFocus.requestFocus()) keyboard?.show()
            }
        }
    }
    // The drawer stays composed while closed (translated off-screen), so its grid scroll persists
    // across opens. When "open at top" is on, reset it to the top as the drawer closes (invisible),
    // so the next open shows the "most used" row / A–Z start instead of the last scroll position.
    val gridState = rememberLazyGridState()
    val workGridState = rememberLazyGridState()
    val privateGridState = rememberLazyGridState()
    // A private app's own one-item menu: the app and where its icon is.
    var privateMenu by remember(uiState.homeProfileId, shownHomeProfile) { mutableStateOf<Pair<AppItem, Rect>?>(null) }
    // The menu goes with the drawer, and with the space when it locks or leaves.
    LaunchedEffect(drawerOpen, uiState.privateSpace?.locked) { privateMenu = null }
    // Android's own "hide when locked" has no broadcast: the view model reads it again at every opening, and
    // at every return to an open drawer (it stays open behind Android's settings, where the setting is).
    DrawerOpenedEffect(drawerOpen, viewModel::onDrawerOpened)
    LaunchedEffect(drawerOpen, uiState.drawerOpensAtTop) {
        // Check the offset too: a short scroll leaves the first row visible (index still 0) but
        // offset > 0, and skipping the reset then would reopen the drawer slightly scrolled.
        // Every page: the Work and Private grids keep their own scroll positions.
        if (!drawerOpen && uiState.drawerOpensAtTop) {
            listOf(gridState, workGridState, privateGridState)
                .filter { it.firstVisibleItemIndex > 0 || it.firstVisibleItemScrollOffset > 0 }
                .forEach { it.scrollToItem(0) }
        }
    }
    // Any way of closing the drawer — a pull-down, Back, an app launched from the results — drops the
    // search focus (which hides the soft keyboard, otherwise left standing over the home screen) and
    // the query, so the drawer reopens on the A–Z list. Not during a drag-out: [drawerOpen] stays
    // true until the drag ends (the drawer-swipe rule), so a lift from the results keeps them.
    // Also every window of the drawer's own (the app menu, the Edit dialog, a folder's card and
    // editor): a press while the drawer was still sliding away ([drawerOpen] holds until the slide
    // ends) would otherwise leave the window standing over the home screen.
    LaunchedEffect(canInteract) {
        if (!canInteract) {
            viewModel.onDrawerClosed()
            focusManager.clearFocus()
            menuTarget = null
            renameTarget = null
            folderCard = null
            editFolder = null
        }
    }

    // HOME pressed → dismiss the popup and every window of the drawer's own (the Edit dialog with its
    // icon picker, a folder's card, a folder's sheet with its Add-apps dialog: separate windows that
    // the drawer sliding away would leave standing over the home screen), drop search focus (which
    // hides the soft keyboard) and reset the query, so the drawer reopens fresh.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                // The menu and editor keep their own app references outside the result list.
                if (viewModel.uiState.value.showingHidden) {
                    menuTarget = null
                    privateMenu = null
                    renameTarget = null
                }
                viewModel.onDrawerStopped()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(homeSignals) {
        homeSignals.collect {
            viewModel.onDrawerClosed()
            privateMenu = null
            menuTarget = null
            renameTarget = null
            folderCard = null
            editFolder = null
            focusManager.clearFocus()
        }
    }

    // Turning the drawer search OFF must clear any active query — the search field (and its clear
    // button) disappear, so an old filter would otherwise strand the grid with no way to reset it.
    LaunchedEffect(uiState.showSearch) {
        if (!uiState.showSearch && uiState.query.isNotBlank()) viewModel.onQueryChange("")
    }

    val badges = if (uiState.showNotificationDots) uiState.badges else emptyMap()

    // The grid's, the card's and the editor's app tap: the launcher's own icon opens Settings, any
    // other app launches. True when the tap was handled (the drawer closed behind a launch); a failed
    // launch keeps the drawer, and the surface the tap came from, open with the ViewModel's notice.
    val openApp: (AppItem) -> Boolean = { app ->
        if (!canInteract) {
            false
        } else if (app.packageName == context.packageName) {
            onOpenSettings()
            true
        } else if (viewModel.onAppClick(app, launchSources?.take(app))) {
            onClose()
            true
        } else {
            false
        }
    }

    // All app icons in the drawer (grid, folder sheet, popup) honour the themed-icons setting and the
    // user's app-label text-size multiplier.
    CompositionLocalProvider(
        LocalThemedIcons provides uiState.useThemedIcons,
        LocalThemeAllIcons provides uiState.themeAllIcons,
        LocalIconPack provides uiState.iconPackPackage,
        LocalIconShape provides uiState.iconShape,
        LocalAppLabelScale provides uiState.appLabelTextScale,
        LocalIconScale provides uiState.iconScale,
        LocalAppLabelLines provides if (uiState.twoLineLabels) 2 else 1,
        LocalDrawerLabelColor provides uiState.labelColor,
    ) {
    // What the drawer paints over what is behind it (DrawerSurface.kt): the user's colour at its opacity, nothing for
    // "Transparent", or a black dim over the user's own picture; its text black or white to match what the drawer
    // really looks like, and its chips and fields on the user's colour (DrawerColors.kt). The drawer's own windows
    // (the folder editor sheet, the add-apps dialog) are opaque and keep the text their solid colour calls for.
    val surface = drawerSurface(uiState.backgroundColor, uiState.backgroundOpacity, uiState.wallpaper != null, uiState.pictureDim)
    val drawerBackground = surface.tint?.let { Color(it) }
    val behindDrawer = uiState.wallpaper?.luminanceFor(windowAspect) ?: behindLuminance
    val drawerPaint = surface.paint?.let { Color(it) } ?: MaterialTheme.colorScheme.surface
    val textIsDark = drawerTextIsDark(
        drawerPaint,
        surface.opacity,
        behindDrawer,
    )
    val opaqueColors = opaqueDrawerColorScheme(MaterialTheme.colorScheme, drawerBackground)
    MaterialTheme(colorScheme = drawerColorScheme(MaterialTheme.colorScheme, drawerBackground, textIsDark)) {
    DrawerExpressiveTheme(drawerBackground) {
    CompositionLocalProvider(LocalDrawerOpaqueColors provides opaqueColors) {
    AppDrawerContent(
        apps = uiState.apps,
        surfacePaint = surface.paint?.let { Color(it) },
        surfaceOpacity = surface.opacity,
        behindLuminance = behindDrawer,
        wallpaper = uiState.wallpaper,
        wallpaperBlur = drawerWallpaperBlur(uiState.blurBehindDrawer, uiState.drawerBlurStrength),
        frequentApps = uiState.frequentApps,
        searchFocus = searchFocus,
        newestApps = uiState.newestApps,
        folders = uiState.folders,
        mixFolders = uiState.mixDrawerFolders,
        query = uiState.query,
        showingHidden = uiState.showingHidden,
        passwordSet = uiState.passwordSet,
        fieldSession = uiState.fieldSession,
        columns = uiState.columns,
        badges = badges,
        badgeShowCount = uiState.notificationDotCount,
        badgeScale = uiState.notificationDotScale,
        showSearch = uiState.showSearch,
        searchAtBottom = uiState.searchAtBottom,
        onQueryChange = viewModel::onQueryChange,
        onFolderClick = { folder, bounds -> if (canInteract) folderCard = OpenedOn(drawnProfile, folder.id to bounds) },
        onFolderLongClick = { if (canInteract) editFolder = OpenedOn(drawnProfile, it.id) },
        onAppClick = { openApp(it) },
        onAppLongClick = { app, bounds -> if (canInteract) menuTarget = OpenedOn(drawnProfile, app to bounds) },
        onDrawerDrag = onDrawerDrag,
        onDrawerSettle = onDrawerSettle,
        dragController = dragController,
        onDragOutStart = {
            // Keep the result under the pointer until the drawer closes, but give up text input now.
            keyboard?.hide()
            onDragOutStart()
        },
        // A drop is for the home profile the drawer shows as the finger lifts: the state is read then, and the
        // view model places nothing if another profile is on by the time it writes.
        onDropOnHome = { app, page, cellX, cellY ->
            viewModel.addToHomeAt(app, page, cellX, cellY, defaultFolderName, uiState.homeProfileId, dragController.shownShortcutAt(page, cellX, cellY))
        },
        homeProfileId = uiState.homeProfileId,
        onDropFolderOnHome = { folder, page, cellX, cellY ->
            viewModel.addFolderToHomeAt(folder, page, cellX, cellY, uiState.homeProfileId, dragController.shownShortcutAt(page, cellX, cellY))
        },
        onDropOnDock = { app, target -> viewModel.dropOnDock(app, target, defaultFolderName, uiState.homeProfileId, uiState.shownDockIds) },
        showLabels = uiState.showLabels,
        showFolderNames = uiState.showFolderNames,
        calc = uiState.calc,
        settingResults = uiState.settingResults,
        contactResults = uiState.contactResults,
        searchPending = uiState.searchPending,
        locked = uiState.desktopLocked,
        gridState = gridState,
        workApps = uiState.workApps,
        workProfile = uiState.workProfile,
        tabs = uiState.tabs,
        selectedTab = uiState.selectedTab,
        onSelectTab = viewModel::selectTab,
        onSetWorkPaused = viewModel::setWorkPaused,
        workGridState = workGridState,
        privateSpace = uiState.privateSpace,
        privateApps = uiState.privateApps,
        onSetPrivateLocked = viewModel::setPrivateLocked,
        onPrivateAppClick = { app -> if (canInteract && viewModel.onPrivateAppClick(app, launchSources?.take(app))) onClose() },
        onPrivateAppLongClick = { app, bounds -> if (canInteract) privateMenu = app to bounds },
        onPrivateInstall = { viewModel.privateInstallSender()?.let { startSystemSender(context, it) } },
        onPrivateSettings = { openPrivateSettings(context, viewModel.privateSettingsTarget()) },
        privateGridState = privateGridState,
        privateResults = uiState.privateResults,
        privateSpaceEntry = uiState.privateSpaceEntry,
        privateIconEpochs = uiState.privateIconEpochs,
        onOpenPrivateSpace = {
            focusManager.clearFocus()
            viewModel.openPrivateSpace()
        },
        // Keep the measured grid and its scroll state while its profile catches up. Moving its
        // layer out of reach also gates touch; the separate popup windows are gated below.
        modifier = modifier.then(if (profileMatches) Modifier else Modifier.clearAndSetSemantics {}
            .graphicsLayer { translationY = size.height }).focusProperties {
            onEnter = { if (!canInteract) cancelFocusChange() }
        }.focusGroup(),
    )

    val privateTarget = privateMenu.takeIf { profileMatches }
    if (privateTarget != null) {
        val (app, bounds) = privateTarget
        val preferAbove = bounds.center.y > windowHeightPx / 2
        val anchorY = (if (preferAbove) bounds.top else bounds.bottom).roundToInt()
        // One item: a private app is not renamed, hidden, pinned or put on the home screen from here, and
        // its shortcuts are not asked for. Uninstalling is done on Android's own page for it.
        IconMenuPopup(
            anchor = IntOffset(bounds.center.x.roundToInt(), anchorY),
            preferAbove = preferAbove,
            items = listOf(
                IconMenuItem(LauncherIcons.Info, stringResource(R.string.app_info)) { AppActions.openAppInfo(context, app) },
            ),
            onDismiss = { privateMenu = null },
            palette = LocalExpressivePalette.current,
        )
    }

    val menu = menuTarget?.takeIf { profileMatches && it.profile == uiState.homeProfileId }?.what
    if (menu != null) {
        val (app, bounds) = menu
        // The ONE state this menu is drawn from: its rows say what the menu offers ("Remove from home" for an
        // app that is there), and its home profile is the one every action below is asked for. An action reads
        // nothing of the state again when it is tapped: the profile can be switched while the menu is open, and
        // "Remove from home" offered for one profile must not remove the app from another's home screen.
        val shown = uiState
        val menuProfile = shown.homeProfileId
        val inHome = app.key in shown.homeKeys
        val inDock = app.key in shown.dockKeys
        // A full visible dock can't show another favorite — offering "Add to dock" would appear to
        // do nothing (the new favorite lands in the invisible hidden tail). Hide the add action then.
        val dockFull = shown.shownDockIds.size >= shown.dockColumns
        // Anchor to the icon's edge (not its centre) so the popup clears it with a small gap: below
        // the cell for top-half icons, above it for bottom-half ones.
        val preferAbove = bounds.center.y > windowHeightPx / 2
        val anchorY = (if (preferAbove) bounds.top else bounds.bottom).roundToInt()
        val anchor = IntOffset(bounds.center.x.roundToInt(), anchorY)
        AppActionPopup(
            app = app,
            anchor = anchor,
            preferAbove = preferAbove,
            // The menu is its own window: handed the drawer's palette so it agrees with the drawer around it.
            palette = LocalExpressivePalette.current,
            // A locked desktop keeps the two rows that change nothing on it, the app's page and its uninstall.
            locked = uiState.desktopLocked,
            actions = listOfNotNull(
                PopupAction(stringResource(R.string.app_info), LauncherIcons.Info, keptWhenLocked = true) {
                    AppActions.openAppInfo(context, app)
                },
                PopupAction(stringResource(R.string.rename), LauncherIcons.Edit) { renameTarget = app },
                PopupAction(
                    stringResource(if (inHome) R.string.remove_from_home else R.string.add_to_home),
                    if (inHome) LauncherIcons.Close else LauncherIcons.Add,
                ) {
                    if (inHome) viewModel.removeFromHome(app, menuProfile) else viewModel.addToHome(app, menuProfile)
                },
                // Offer "Remove from dock" for a member, "Add to dock" only when a visible slot is
                // free; a full dock hides the add action instead of appearing to do nothing.
                if (inDock) {
                    PopupAction(stringResource(R.string.remove_from_dock), LauncherIcons.Close) {
                        viewModel.removeFromDock(app, menuProfile)
                    }
                } else if (!dockFull) {
                    PopupAction(stringResource(R.string.add_to_dock), LauncherIcons.Add) {
                        viewModel.addToDock(app, menuProfile, shown.shownDockIds)
                    }
                } else {
                    null
                },
                // Not for an app that is hidden already (one the search found because it was asked to find
                // hidden apps, discussion #34): there is nothing left to hide. It is shown again in Settings.
                if (app.key in shown.hiddenApps) {
                    null
                } else {
                    PopupAction(stringResource(R.string.hide_app), LauncherIcons.VisibilityOff) { viewModel.hideApp(app) }
                },
                PopupAction(stringResource(R.string.uninstall), LauncherIcons.Delete, keptWhenLocked = true) {
                    AppActions.uninstall(context, app)
                },
            ),
            onDismiss = { menuTarget = null },
            onPinShortcut = { item -> viewModel.pinShortcut(item, menuProfile) },
            onWidgets = if (uiState.desktopLocked) null else onShowWidgets?.let { { it(app) } },
            // Opened at the lift, under the still-held finger (issue #12).
            held = dragController.isDragging,
        )
    }

    // A window of its own, opaque: the text its surface calls for, not the see-through drawer's (OpaqueDrawerSurface).
    renameTarget?.takeIf { profileMatches }?.let { app -> OpaqueDrawerSurface {
        EditAppDialog(
            app = app,
            onSave = { name, icon -> viewModel.editApp(app, name, icon) },
            onReset = { viewModel.resetApp(app) },
            onDismiss = { renameTarget = null },
        )
    } }

    // Close the folder's card/editor if its folder was deleted (or all members removed and it's gone).
    LaunchedEffect(editFolder, folderCard, uiState.folders) {
        if (editFolder != null && uiState.folders.none { it.id == editFolder?.what }) editFolder = null
        if (folderCard != null && uiState.folders.none { it.id == folderCard?.what?.first }) folderCard = null
    }
    val card = folderCard?.takeIf { profileMatches && it.profile == uiState.homeProfileId }?.what
    val cardFolder = card?.let { (id, _) -> uiState.folders.firstOrNull { it.id == id } }
    if (card != null && cardFolder != null) {
        DrawerFolderCard(
            folder = cardFolder,
            bounds = card.second,
            columns = uiState.folderColumns,
            style = uiState.folderStyle,
            backdrop = shownDrawerSurface(drawerPaint, surface.opacity, behindDrawer).toArgb(),
            badges = badges,
            badgeShowCount = uiState.notificationDotCount,
            badgeScale = uiState.notificationDotScale,
            onAppClick = { if (openApp(it)) folderCard = null },
            // The menu asks the desktop's lock itself (AppActionPopup): locked, it puts no app on the home
            // screen or the dock from here either.
            onAppLongClick = { app, bounds -> if (canInteract) menuTarget = OpenedOn(drawnProfile, app to bounds) },
            onDismiss = { folderCard = null },
        )
    }
    // The ONE state the editor is drawn from, and only while it is a state of the profile the editor was opened
    // on: the folder it shows is that profile's folder, and every change below is asked for that profile. A
    // folder's id alone does not say which folder is meant: a profile made as a copy has folders with the same ids.
    val edited = uiState
    val editing = editFolder?.takeIf { profileMatches && it.profile == edited.homeProfileId }
    val editedProfile = edited.homeProfileId
    val openFolder = editing?.let { opened -> edited.folders.firstOrNull { it.id == opened.what } }
    if (openFolder != null) OpaqueDrawerSurface {
        DrawerFolderSheet(
            folder = openFolder,
            candidateApps = edited.folderCandidates,
            columns = edited.folderColumns,
            badges = badges,
            badgeShowCount = edited.notificationDotCount,
            badgeScale = edited.notificationDotScale,
            onRename = { viewModel.renameDrawerFolder(openFolder.id, it, editedProfile) },
            onSetIcon = { viewModel.setDrawerFolderIcon(openFolder.id, it, editedProfile) },
            onAppClick = { if (openApp(it)) editFolder = null },
            onRemoveApp = { viewModel.removeAppFromDrawerFolder(openFolder.id, it.key, editedProfile) },
            onAddApps = { keys -> viewModel.addAppsToDrawerFolder(openFolder.id, keys, editedProfile) },
            onSortByName = { viewModel.sortDrawerFolderByName(openFolder.id, editedProfile) },
            // Sorted A-Z the order is not the user's to change, and one folder has nowhere to go.
            onMove = if (edited.sortDrawerFolders || edited.mixDrawerFolders || edited.folders.size < 2) {
                null
            } else {
                { by -> viewModel.moveDrawerFolder(openFolder.id, by, editedProfile) }
            },
            canMoveEarlier = edited.folders.indexOf(openFolder) > 0,
            canMoveLater = edited.folders.indexOf(openFolder) < edited.folders.lastIndex,
            onDelete = {
                viewModel.deleteDrawerFolder(openFolder.id, editedProfile)
                editFolder = null
            },
            onDismiss = { editFolder = null },
        )
    }
    }
    }
    }
    }
}

/** The test tag of the card a tap opens a drawer folder as. */
internal const val DRAWER_FOLDER_CARD_TAG = "drawer-folder-card"

/** The drawer's search field and its "most used" card, for tests of where they sit. */
internal const val DRAWER_SEARCH_FIELD_TAG = "drawer-search-field"
internal const val DRAWER_FREQUENT_TAG = "drawer-most-used"

/** The test tag of the scrolling list of apps on that card. */
internal const val DRAWER_FOLDER_ROWS_TAG = "drawer-folder-rows"

/** What the drawer has open ([what]: an app's menu, a folder's card, a folder's editor) with the home profile
 *  whose drawer it was opened on. */
private data class OpenedOn<T>(val profile: Long, val what: T)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppDrawerContent(
    apps: List<AppItem>,
    /** What the surface paints over the wallpaper or the own picture, or null for the theme's surface
     *  ([drawerSurface]): the user's colour, or black over the picture. */
    surfacePaint: Color?,
    /** How much of [surfacePaint] shows (issue #21): 1 = the solid drawer, 0 = nothing of it. */
    surfaceOpacity: Float,
    /** The relative luminance of what is behind the surface (the wallpaper, or the user's own picture): the
     *  see-through search field picks its text by it. */
    behindLuminance: Float,
    /** The user's own picture under the surface, or null for the system wallpaper through the window. */
    wallpaper: DrawerWallpaper?,
    /** How much the own picture is blurred inside the window ([drawerWallpaperBlur]). */
    wallpaperBlur: Dp,
    frequentApps: List<AppItem>,
    searchFocus: FocusRequester,
    newestApps: Boolean,
    folders: List<DrawerFolderUi>,
    /** Issue #22: the folders seated among the apps by name instead of leading the grid. */
    mixFolders: Boolean,
    query: String,
    showingHidden: Boolean,
    passwordSet: Boolean,
    fieldSession: Long,
    columns: Int,
    badges: Map<String, Int>,
    badgeShowCount: Boolean,
    badgeScale: Float,
    showSearch: Boolean,
    /** Issue #33: the search field under the apps, in reach of the thumb, the "most used" card right above it. */
    searchAtBottom: Boolean,
    onQueryChange: (String) -> Unit,
    onFolderClick: (DrawerFolderUi, Rect) -> Unit,
    onFolderLongClick: (DrawerFolderUi) -> Unit,
    onAppClick: (AppItem) -> Unit,
    onAppLongClick: (AppItem, Rect) -> Unit,
    onDrawerDrag: (Float) -> Unit,
    onDrawerSettle: (Float) -> Unit,
    dragController: HomeDragController,
    onDragOutStart: () -> Unit,
    onDropOnHome: (AppItem, Int, Int, Int) -> Unit,
    /** The home profile whose drawer this is: a folder is lifted in it, and its drag ends when another comes on. */
    homeProfileId: Long,
    /** A folder dragged out of the drawer and dropped on a home cell: a copy of it is made there. */
    onDropFolderOnHome: (DrawerFolderUi, Int, Int, Int) -> Unit,
    /** An icon released over the dock where it can land (see [HomeDragController.dockAccepts]). */
    onDropOnDock: (AppItem, DockTarget) -> Unit,
    showLabels: Boolean,
    showFolderNames: Boolean,
    calc: SearchResult.Calculation?,
    searchPending: Boolean,
    settingResults: List<SearchResult.Setting>,
    contactResults: List<SearchResult.Contact>,
    locked: Boolean,
    gridState: LazyGridState,
    workApps: List<AppItem>,
    workProfile: WorkProfileUi?,
    tabs: List<DrawerTab>,
    selectedTab: DrawerTab,
    onSelectTab: (DrawerTab) -> Unit,
    onSetWorkPaused: (Boolean) -> Unit,
    workGridState: LazyGridState,
    privateSpace: PrivateSpaceUi?,
    privateApps: List<AppItem>,
    onSetPrivateLocked: (Boolean) -> Unit,
    onPrivateAppClick: (AppItem) -> Unit,
    onPrivateAppLongClick: (AppItem, Rect) -> Unit,
    onPrivateInstall: () -> Unit,
    onPrivateSettings: () -> Unit,
    privateGridState: LazyGridState,
    privateResults: List<AppItem>,
    privateSpaceEntry: Boolean,
    onOpenPrivateSpace: () -> Unit,
    privateIconEpochs: IconEpochs,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    // Finger-following pull-to-close: when the grid is at the top and the user keeps dragging down,
    // the leftover over-scroll reaches onPostScroll as a positive y — feed it to the shared drawer
    // progress so the drawer tracks the finger; the fling velocity settles it open/closed.
    val pullConnection = remember(onDrawerDrag, onDrawerSettle) {
        object : NestedScrollConnection {
            private var pulling = false
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                // While pulling, an upward scroll re-opens the drawer rather than scrolling the list.
                if (pulling && available.y < 0f) {
                    onDrawerDrag(available.y)
                    return available
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                // Only the FINGER may start a pull-to-close. A fast downward fling that lands the grid
                // at its top delivers its leftover as Fling-source deltas here — feeding those in set
                // `pulling` and let onPreFling slam the drawer shut when the user only meant to scroll
                // to the top. Fling leftovers now go to the grid's stretch overscroll instead.
                if (available.y > 0f && source == NestedScrollSource.UserInput) {
                    pulling = true
                    onDrawerDrag(available.y)
                    return available
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pulling) {
                    pulling = false
                    onDrawerSettle(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                // Safety net: a pull-to-close that ends without a fling (e.g. a slow drag, finger
                // lifted) would otherwise never reach onPreFling, leaving `pulling` stuck true and the
                // drawer half-open. Reset here and settle on whatever velocity remains.
                if (pulling) {
                    pulling = false
                    onDrawerSettle(consumed.y + available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    Box(modifier = modifier) {
    // The user's own picture (Settings > App drawer), blurred inside the window, under the surface at its opacity.
    if (wallpaper != null) {
        DrawerWallpaperPicture(file = wallpaper.file, blur = wallpaperBlur, modifier = Modifier.matchParentSize().testTag(DRAWER_WALLPAPER_TAG))
    }
    Surface(modifier = Modifier.fillMaxSize(), color = (surfacePaint ?: MaterialTheme.colorScheme.surface).copy(alpha = surfaceOpacity)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .nestedScroll(pullConnection),
        ) {
            DragHandle()
            // Issue #33: asked for, the field sits under the apps, in reach of the thumb on a tall phone, and the
            // "most used" card sits right above it instead of leading the grid.
            val fieldAtBottom = showSearch && searchAtBottom
            val drawerFocus = LocalFocusManager.current
            val searchField: @Composable () -> Unit = {
                // A pill in the container colour with what is read on a container; no underline. On a see-through
                // drawer the pill is as see-through, and its text is what reads on what shows through it.
                val palette = LocalExpressivePalette.current
                val drawerColour = surfacePaint ?: MaterialTheme.colorScheme.surface
                // The theme's selection colour is the scheme's primary; the field keeps it where it reads.
                val accent = MaterialTheme.colorScheme.primary
                val field = remember(palette, drawerColour, surfaceOpacity, behindLuminance, accent) {
                    drawerSearchFieldColors(palette, drawerColour, surfaceOpacity, behindLuminance, accent)
                }
                DrawerSearchField(
                    query = query,
                    passwordSet = passwordSet,
                    fieldSession = fieldSession,
                    restoreFocus = showingHidden,
                    onQueryChange = onQueryChange,
                    colors = field,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .onPreviewKeyEvent { event ->
                            // A single-line field consumes Up itself. From the empty bottom field it should
                            // reach a visible app above, just as Tab can reach it.
                            fieldAtBottom && query.isEmpty() && event.key == Key.DirectionUp &&
                                event.type == KeyEventType.KeyDown && !event.isShiftPressed && !event.isCtrlPressed &&
                                !event.isAltPressed && !event.isMetaPressed && drawerFocus.moveFocus(FocusDirection.Up)
                        }
                        .focusProperties { canFocus = !dragController.isIncomingFrom(DragSource.Drawer) }
                        .focusRequester(searchFocus)
                        .testTag(DRAWER_SEARCH_FIELD_TAG),
                )
            }
            if (showSearch && !fieldAtBottom) searchField()
            val context = LocalContext.current
            val hiddenList = showingHidden && query.isBlank()
            val searching = hiddenList || query.isNotBlank()
            var gridWidthPx by remember { mutableStateOf(0) }
            val density = LocalDensity.current
            // Icon size derived from the column width so 6–7 columns fit a narrow screen (the fixed
            // 56dp default bled into neighbouring cells there). 56dp until the grid is measured.
            // The user's icon-size setting scales the nominal 56dp before the column clamp.
            val nominalIconSize = 56.dp * LocalIconScale.current
            val drawerIconSize = if (gridWidthPx > 0 && columns > 0) {
                iconSizeForCell(with(density) { (gridWidthPx.toFloat() / columns).toDp() }, nominalIconSize)
            } else {
                nominalIconSize
            }
            // One grid shape for every page — the Personal page (the idle drawer as before), the
            // Work page and the search results — so they all measure the same icon size.
            @Composable
            fun DrawerGrid(state: LazyGridState, bottomPadding: Dp, content: LazyGridScope.() -> Unit) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = state,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp + bottomPadding),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp)
                        .onSizeChanged { gridWidthPx = it.width },
                    content = content,
                )
            }
            val frequentCard: @Composable () -> Unit = {
                FrequentAppsCard(
                    apps = frequentApps,
                    newest = newestApps,
                    columns = columns,
                    badges = badges,
                    badgeShowCount = badgeShowCount,
                    badgeScale = badgeScale,
                    showLabels = showLabels,
                    iconSize = drawerIconSize,
                    onAppClick = onAppClick,
                    onAppLongClick = onAppLongClick,
                )
            }
            val entries = remember(folders, apps, mixFolders) { drawerEntries(folders, apps, mixFolders) }
            val hasTopCard = frequentApps.isNotEmpty() && !searchAtBottom
            DisposableEffect(gridState, hasTopCard) {
                // Keep the absolute top on insertion, before the grid measures with its old app key.
                // A reader partway down keeps the grid's ordinary keyed scroll anchor.
                if (hasTopCard && gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0) {
                    gridState.requestScrollToItem(0)
                }
                onDispose {}
            }
            val idleContent: LazyGridScope.() -> Unit = {
                run {
                    if (hasTopCard) {
                        item(span = { GridItemSpan(maxLineSpan) }, contentType = { "frequent" }) {
                            frequentCard()
                        }
                    }
                    // The folders lead, or sit among the apps by name (issue #22); each tile keeps its
                    // own key either way, so a switch of the setting moves the tiles, not their state.
                    items(
                        items = entries,
                        key = { it.key },
                        contentType = { if (it is DrawerEntry.Folder) "folder" else "app" },
                    ) { entry ->
                        when (entry) {
                            is DrawerEntry.Folder -> DrawerFolderTile(
                                folder = entry.folder,
                                showLabel = showLabels && showFolderNames,
                                tileSize = drawerIconSize,
                                // Aggregated like the home-screen FolderIcon: members left the flat A–Z
                                // grid, so without this their unread badges vanished from the drawer.
                                badgeCount = entry.folder.apps.sumOf { badges[it.badgeKey] ?: 0 },
                                badgeShowCount = badgeShowCount,
                                badgeScale = badgeScale,
                                onClick = { bounds -> onFolderClick(entry.folder, bounds) },
                                onLongClick = { onFolderLongClick(entry.folder) },
                                dragController = dragController,
                                onDragOutStart = onDragOutStart,
                                onDropOnHome = { page, cellX, cellY -> onDropFolderOnHome(entry.folder, page, cellX, cellY) },
                                haptics = haptics,
                                locked = locked,
                                profile = homeProfileId,
                            )
                            is DrawerEntry.App -> DrawerAppCell(entry.app, badges, badgeShowCount, badgeScale, showLabels,
                                drawerIconSize, onAppClick, onAppLongClick, dragController, onDragOutStart, onDropOnHome,
                                onDropOnDock, haptics, locked)
                        }
                    }
                }
            }
            val searchContent: LazyGridScope.() -> Unit = {
                run {
                    calc?.let { c ->
                        item(span = { GridItemSpan(maxLineSpan) }, contentType = { "calc" }) {
                            val copiedMsg = stringResource(R.string.search_calc_copied)
                            CalcResultCard(c) {
                                val clip = context.getSystemService(android.content.ClipboardManager::class.java)
                                clip?.setPrimaryClip(android.content.ClipData.newPlainText("result", c.result))
                                android.widget.Toast.makeText(context, copiedMsg, android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    if (privateSpaceEntry) {
                        item(key = "private-space-entry", span = { GridItemSpan(maxLineSpan) }, contentType = { "private-space" }) {
                            PrivateSpaceEntryRow(onOpen = onOpenPrivateSpace)
                        }
                    }
                    if (hiddenList || apps.isNotEmpty() || privateResults.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, contentType = { "header" }) {
                            ExpressiveSectionTitle(stringResource(if (hiddenList) R.string.drawer_hidden_apps else R.string.search_section_apps), color = MaterialTheme.colorScheme.onSurface)
                        }
                        appCells(apps, badges, badgeShowCount, badgeScale, showLabels, drawerIconSize, onAppClick,
                            onAppLongClick, dragController, onDragOutStart, onDropOnHome, onDropOnDock, haptics, locked)
                        // The private space's matches, after the others: each wears a lock, starts through the
                        // private space's own start and stays where it is (a hold opens the one-item menu).
                        appCells(privateResults, emptyMap(), badgeShowCount, badgeScale, showLabels, drawerIconSize,
                            onPrivateAppClick, onPrivateAppLongClick, dragController, onDragOutStart, onDropOnHome,
                            onDropOnDock, haptics, locked, liftable = false, privateMark = true,
                            iconEpochs = privateIconEpochs)
                    }
                    if (settingResults.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, contentType = { "header" }) {
                            ExpressiveSectionTitle(stringResource(R.string.search_section_settings), color = MaterialTheme.colorScheme.onSurface)
                        }
                        items(items = settingResults, key = { it.id }, span = { GridItemSpan(maxLineSpan) },
                            contentType = { "setting" }) { setting ->
                            ExpressiveActionRow(label = setting.title, description = "") {
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(setting.action)
                                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            }
                        }
                    }
                    if (contactResults.isNotEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, contentType = { "header" }) {
                            ExpressiveSectionTitle(stringResource(R.string.search_section_contacts), color = MaterialTheme.colorScheme.onSurface)
                        }
                        items(items = contactResults, key = { it.id }, span = { GridItemSpan(maxLineSpan) },
                            contentType = { "contact" }) { contact ->
                            ContactResultRow(contact)
                        }
                    }
                    // No app, setting, contact or calculator hit: say so — a silently empty grid
                    // under the search box was indistinguishable from a stuck drawer. Not while the
                    // results are still the previous query's: that flashed "No results" on the first
                    // letter of every search.
                    if (!searchPending && calc == null && apps.isEmpty() && settingResults.isEmpty() && contactResults.isEmpty() &&
                        privateResults.isEmpty() && !privateSpaceEntry
                    ) {
                        item(span = { GridItemSpan(maxLineSpan) }, contentType = { "empty" }) {
                            Text(
                                text = stringResource(R.string.search_no_results),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 24.dp),
                            )
                        }
                    }
                }
            }
            // The stored tab goes back to Personal whenever its tab goes (a profile removed, the last
            // work app hidden), also while a search covers the pages: the pager must not reopen on
            // that tab the next time it reappears. [selectedTab] is always one of [tabs].
            LaunchedEffect(tabs) { onSelectTab(selectedTab) }
            val pages: @Composable () -> Unit = {
            if (searching) {
                DrawerGrid(gridState, 0.dp, searchContent)
            } else {
                // With only the Personal tab this is exactly the 0.9.1 drawer: no tab row, no pager.
                // Otherwise the pager owns the tab while it is on screen (PagerTabRow); the ViewModel
                // stores the page it rests on, which is where a pager rebuilt after a search starts.
                DrawerTabPages(
                    tabs = tabs,
                    storedTab = selectedTab,
                    onSelectTab = onSelectTab,
                    privateLocked = privateSpace?.locked == true,
                    // A lifted icon must never start a page swipe under the finger.
                    userScrollEnabled = !dragController.isDragging,
                ) { tab ->
                    when (tab) {
                        DrawerTab.Personal -> if (searchAtBottom) {
                            PersonalGridWithFrequentCard(
                                searchFocus = searchFocus.takeIf { showSearch && !dragController.isIncomingFrom(DragSource.Drawer) },
                                minimumGridHeight = 8.dp + maxOf(48.dp, drawerIconSize) + 8.dp,
                                grid = { DrawerGrid(gridState, 0.dp, idleContent) },
                                card = {
                                    if (frequentApps.isNotEmpty()) {
                                        Box(Modifier.padding(start = 12.dp, end = 12.dp, top = CardTop)) {
                                            frequentCard()
                                        }
                                    }
                                },
                            )
                        } else {
                            DrawerGrid(gridState, 0.dp, idleContent)
                        }
                        DrawerTab.Work -> if (workProfile != null) {
                            WorkPage(
                                workProfile = workProfile,
                                onSetWorkPaused = onSetWorkPaused,
                                // The page reserves the floating button's measured height under the last row.
                                grid = { bottomPadding ->
                                    DrawerGrid(workGridState, bottomPadding) {
                                        appCells(workApps, badges, badgeShowCount, badgeScale, showLabels, drawerIconSize,
                                            onAppClick, onAppLongClick, dragController, onDragOutStart, onDropOnHome,
                                            onDropOnDock, haptics, locked)
                                    }
                                },
                            )
                        }
                        DrawerTab.Private -> if (privateSpace != null) {
                            PrivatePage(
                                space = privateSpace,
                                onSetLocked = onSetPrivateLocked,
                                onOpenSettings = onPrivateSettings,
                                grid = { bottomPadding ->
                                    DrawerGrid(privateGridState, bottomPadding) {
                                        // The drawer's own grid; no dots (a private notification is not read) and
                                        // nothing to pick up: a hold opens the one-item menu.
                                        appCells(privateApps, emptyMap(), badgeShowCount, badgeScale, showLabels, drawerIconSize,
                                            onPrivateAppClick, onPrivateAppLongClick, dragController, onDragOutStart,
                                            onDropOnHome, onDropOnDock, haptics, locked, liftable = false,
                                            iconEpochs = privateIconEpochs)
                                        if (privateSpace.canInstall) privateInstallTile(drawerIconSize, showLabels, onPrivateInstall)
                                    }
                                },
                            )
                        }
                    }
                }
            }
            }
            if (fieldAtBottom) {
                // A column, not a box: with a second tab the pages are a tab row and the pager under it
                // (DrawerTabPages emits both into its caller's column), and a box laid the pager over the row.
                Column(modifier = Modifier.weight(1f)) { pages() }
                searchField()
            } else {
                pages()
            }
        }
    }
    }
}

/** The tab row and bottom search field have their space already. Keep a tappable row in the grid,
 * including its padding, before giving any of the Personal page to the optional card. */
@Composable
private fun PersonalGridWithFrequentCard(
    searchFocus: FocusRequester?,
    minimumGridHeight: Dp,
    grid: @Composable () -> Unit,
    card: @Composable () -> Unit,
) {
    var cardVisible by remember { mutableStateOf(false) }
    var cardHasFocus by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(cardVisible, cardHasFocus, searchFocus) {
        if (!cardVisible && cardHasFocus) {
            if (searchFocus != null) searchFocus.requestFocus() else focusManager.clearFocus()
        }
    }
    Layout(content = {
        Box { grid() }
        Box(
            Modifier
                .onFocusChanged { cardHasFocus = it.hasFocus }
                .onPreviewKeyEvent { !cardVisible && it.key.isButtonKey }
                .focusGroup(),
        ) { card() }
    }) { (gridBox, cardBox), constraints ->
        val available = (constraints.maxHeight - minimumGridHeight.roundToPx()).coerceAtLeast(0)
        val measuredCard = cardBox.measure(constraints.copy(minHeight = 0, maxHeight = available))
        // A card without even its first row measures only its outer and inner padding.
        val fits = measuredCard.height > CardTop.roundToPx() + 3 * CardPadding.roundToPx()
        cardVisible = fits
        val cardHeight = if (fits) measuredCard.height else 0
        val gridArea = gridBox.measure(constraints.copy(
            minHeight = (constraints.minHeight - cardHeight).coerceAtLeast(0),
            maxHeight = constraints.maxHeight - cardHeight,
        ))
        layout(gridArea.width, gridArea.height + cardHeight) {
            gridArea.placeRelative(0, 0)
            if (fits) measuredCard.placeRelative(0, gridArea.height)
        }
    }
}

private val CardTop = 8.dp
private val CardPadding = 10.dp

internal val LocalCardComposition = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * The drawer's search field: a pill in [colors], with no underline. Everything on it takes [colors]' content
 * colour, the hint too: it follows the pill, not the drawer's text (a solid yellow pill keeps dark text while the
 * labels around it are white). [placeholder] is the hint; it is composed inside the field, so a test's probe there
 * sees the selection colours the field's text really gets.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun DrawerSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    colors: SearchFieldColors,
    modifier: Modifier = Modifier,
    passwordSet: Boolean = false,
    fieldSession: Long = 0,
    restoreFocus: Boolean = false,
    placeholder: @Composable () -> Unit = { Text(stringResource(R.string.app_drawer_search_hint)) },
) {
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    // A matched value must leave the field's own undo history as well as the view model.
    androidx.compose.runtime.key(fieldSession) {
        val refocus = remember { restoreFocus && focused }
        LaunchedEffect(Unit) { if (refocus) focus.requestFocus() }
        val interceptor = remember(passwordSet) {
            PlatformTextInputInterceptor { request, next ->
                next.startInputMethod { info ->
                    request.createInputConnection(info).also {
                        if (passwordSet) {
                            info.inputType = info.inputType or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                            info.imeOptions = info.imeOptions or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                        }
                    }
                }
            }
        }
        InterceptPlatformTextInput(interceptor) {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                keyboardOptions = if (passwordSet) {
                    KeyboardOptions(autoCorrectEnabled = false, capitalization = KeyboardCapitalization.None)
                } else {
                    KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
                },
                singleLine = true,
                placeholder = placeholder,
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(
                                painter = painterResource(LauncherIcons.Close),
                                contentDescription = stringResource(R.string.search_clear),
                                tint = colors.content,
                            )
                        }
                    }
                },
                shape = PillShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = colors.container,
                    unfocusedContainerColor = colors.container,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = colors.content,
                    focusedTextColor = colors.content,
                    unfocusedTextColor = colors.content,
                    focusedPlaceholderColor = colors.content,
                    unfocusedPlaceholderColor = colors.content,
                    // Not the theme's: the handles and the highlight are fitted to what the field looks like.
                    selectionColors = TextSelectionColors(
                        handleColor = colors.selectionHandle,
                        backgroundColor = colors.selectionBackground,
                    ),
                ),
                modifier = modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused },
            )
        }
    }
}

/** Visual pull-down affordance: a small pill below the status bar. */
@Composable
private fun DragHandle() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(width = 36.dp, height = 4.dp)
                .background(
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    shape = RoundedCornerShape(2.dp),
                ),
        )
    }
}

/**
 * A drawer folder tile: a rounded 2×2 preview of its first apps + label. A tap opens the folder's card
 * ([onClick] gets the tile's root bounds to anchor it by). A hold lifts the folder, with the haptic of an
 * app's: pulled away it is dragged out of the drawer, like an app, and a copy of it is dropped on the home
 * screen ([onDropOnHome]); released where it was lifted it opens the editor ([onLongClick]). A folder that
 * cannot be lifted (it holds no apps, or the desktop is locked) opens the editor at the hold, as it always did.
 */
@Composable
private fun DrawerFolderTile(
    folder: DrawerFolderUi,
    showLabel: Boolean,
    onClick: (Rect) -> Unit,
    onLongClick: () -> Unit,
    dragController: HomeDragController,
    onDragOutStart: () -> Unit,
    onDropOnHome: (page: Int, cellX: Int, cellY: Int) -> Unit,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback,
    locked: Boolean,
    /** The home profile whose folder this is. */
    profile: Long,
    tileSize: Dp = 56.dp,
    badgeCount: Int = 0,
    badgeShowCount: Boolean = true,
    badgeScale: Float = 1f,
) {
    // The gesture lives as long as the folder's id in ONE home profile, and acts on the folder as it is NOW
    // (its apps and its icon change under it), through the callbacks as they are now. Another profile's
    // folder of the same id (a copy has one) is another folder: with the gesture living on over a switch,
    // the finger still showed the folder it had lifted while the callbacks were the other profile's already,
    // and the release dropped THAT folder on the home screen. With another profile the gesture starts anew,
    // and what was lifted is let go (the `finally` of the drag).
    val currentProfile by rememberUpdatedState(profile)
    val currentFolder by rememberUpdatedState(folder)
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongClick by rememberUpdatedState(onLongClick)
    val currentOnDragOutStart by rememberUpdatedState(onDragOutStart)
    val currentOnDropOnHome by rememberUpdatedState(onDropOnHome)
    // [bounds] anchors the card and is clipped by the grid; [origin] is the tile's real top-left, which a tile
    // half scrolled under the grid's top edge still needs for the finger's position.
    var bounds by remember(folder.id) { mutableStateOf(Rect.Zero) }
    var origin by remember(folder.id) { mutableStateOf(Offset.Zero) }
    val editLabel = stringResource(R.string.folder_edit)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { bounds = it.boundsInRoot(); origin = it.positionInRoot() }
            // One node for accessibility services with the actions a clickable tile had; the pointer gesture
            // below never reaches them. The hold's label is what TalkBack reads for it: the editor has no
            // other way in.
            .semantics(mergeDescendants = true) {
                onClick { currentOnClick(bounds); true }
                onLongClick(label = editLabel) { currentOnLongClick(); true }
            }
            // And for a keyboard or a D-pad, which the pointer gesture below does not answer either: the tile
            // takes focus, Enter opens the card and the key held down the editor.
            .keyClickable(onClick = { currentOnClick(bounds) }, onLongClick = { currentOnLongClick() })
            // The app tiles' gesture: nothing is consumed until the hold completes, so a quick drag still
            // scrolls the grid.
            .pointerInput(folder.id, locked, profile) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = viewConfiguration.touchSlop
                    // 0 = long-press (timed out still), 1 = tap, 2 = scroll/abandon.
                    var outcome = 0
                    var holdPos = down.position
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id }
                            if (c == null) {
                                outcome = 2
                                return@withTimeoutOrNull
                            }
                            if (!c.pressed) {
                                outcome = 1
                                return@withTimeoutOrNull
                            }
                            if (c.isConsumed ||
                                abs(c.position.y - down.position.y) > slop ||
                                !IconPress.staysOnIcon(c.position, size, slop)
                            ) {
                                outcome = 2
                                return@withTimeoutOrNull
                            }
                            holdPos = c.position
                            // The Personal / Work pager's claim of a sideways swipe shows only in the Final
                            // pass (see the app tile).
                            awaitPointerEvent(PointerEventPass.Final)
                            if (c.isConsumed) {
                                outcome = 2
                                return@withTimeoutOrNull
                            }
                        }
                    }
                    when (outcome) {
                        1 -> {
                            currentOnClick(bounds)
                            return@awaitEachGesture
                        }
                        2 -> return@awaitEachGesture
                    }
                    val lifted = currentFolder
                    // Nothing to copy, or a locked desktop: the hold opens the editor, as it always did.
                    if (locked || lifted.apps.isEmpty()) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        currentOnLongClick()
                        return@awaitEachGesture
                    }
                    val token = Any()
                    val payload = DraggedDrawerFolder(lifted.name, lifted.apps, lifted.icon)
                    if (!dragController.startDrawerFolder(payload, origin + holdPos, token)) return@awaitEachGesture
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    val dragStartPx = IconPress.DragStartThreshold.toPx()
                    try {
                        val completed = drag(down.id) { change ->
                            change.consume()
                            if (!dragController.owns(token)) return@drag
                            // Only a pull past the threshold is a drag out of the drawer: a hold that
                            // merely wobbles still releases into the editor.
                            if (!dragController.moving && IconPress.startsDrag(change.position, holdPos, dragStartPx)) {
                                dragController.beginMove()
                                currentOnDragOutStart()
                            }
                            if (dragController.moving) dragController.update(origin + change.position)
                        }
                        // Nothing on release once HOME cancelled the lift, or with another profile on than
                        // the one the folder was lifted in ([profile] is this gesture's own, its key).
                        val live = completed && dragController.owns(token) && currentProfile == profile
                        when {
                            !live -> Unit
                            // Released where it was lifted: the editor.
                            !dragController.moving -> currentOnLongClick()
                            // A copy lands on the home grid only; anywhere else nothing is made.
                            dragController.isOverGrid(dragController.rootPosition) -> {
                                val (page, cx, cy) = dragController.cellAt(dragController.rootPosition)
                                currentOnDropOnHome(page, cx, cy)
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        }
                    } finally {
                        dragController.stop(token)
                    }
                }
            }
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // EVERYTHING inside scales with the tile — padding and gaps included. A fixed padding/gap
        // with linearly scaled icons inverted the margin below ~45dp tiles (6–7 drawer columns on a
        // narrow screen), squeezing the 2×2 preview asymmetrically out of its card.
        Box(contentAlignment = Alignment.TopEnd) {
            // The label speaks the name while it is on screen; without one (names or labels off)
            // the preview does, once (a picked icon already describes itself).
            DrawerFolderGlyph(folder, folder.icon, tileSize, spokenName = if (showLabel) null else folder.name)
            NotificationBadge(count = badgeCount, showCount = badgeShowCount, scale = badgeScale)
        }
        if (showLabel) {
            AppLabel(
                text = folder.name,
                color = drawerLabelColor(LocalDrawerLabelColor.current, MaterialTheme.colorScheme.onSurface),
            )
        }
    }
}

/** A drawer folder's picture: the [icon] picked for it, else a 2×2 preview of its first apps,
 *  described as [spokenName] when the tile shows no label. */
@Composable
private fun DrawerFolderGlyph(folder: DrawerFolderUi, icon: CustomIcon?, tileSize: Dp, spokenName: String?) {
    if (icon != null) {
        // Its pack uninstalled or its picture gone: the preview again, never a blank tile.
        PickedIcon(icon, tileSize, contentDescription = folder.name, fallback = { DrawerFolderPreview(folder, tileSize, spokenName) })
    } else {
        DrawerFolderPreview(folder, tileSize, spokenName)
    }
}

/** A drawer folder's 2×2 preview of its first four apps. EVERYTHING inside scales with the tile —
 *  padding and gaps included: a fixed padding/gap with linearly scaled icons inverted the margin
 *  below ~45dp tiles (6–7 drawer columns on a narrow screen), squeezing the preview asymmetrically
 *  out of its card. */
@Composable
internal fun DrawerFolderPreview(folder: DrawerFolderUi, tileSize: Dp, contentDescription: String?) {
    FolderPlate(tileSize, MaterialTheme.colorScheme.surfaceVariant, contentDescription, drawer = true) { index, mini ->
        FolderSlot(folder.apps.getOrNull(index), mini)
    }
}

@Composable
private fun FolderSlot(app: AppItem?, size: Dp) {
    if (app == null) {
        Spacer(Modifier.size(size))
    } else {
        AppIcon(appItem = app, labelColor = Color.Transparent, showLabel = false, iconSize = size)
    }
}

/**
 * A tapped folder: its apps in a card by its tile, as the home screen opens a folder — the thumb
 * stays where it was instead of travelling to a sheet at the bottom. A tap launches the app and a hold
 * opens the app's own menu, as in the grid (issue #31; its short form on a locked desktop, as in the grid); nothing
 * on the card changes the folder, that is
 * the editor's (a long-press on the tile away), so ordinary use cannot rename, empty or delete a folder
 * by accident.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DrawerFolderCard(
    folder: DrawerFolderUi,
    bounds: Rect,
    /** Icons per row (Settings > Folders > Folder columns, shared with the home screen's folders). */
    columns: Int,
    /** App names, icon size, row spacing and the drawer folder's colours. */
    style: org.arkikeskus.launcher.model.FolderStyle,
    backdrop: Int,
    badges: Map<String, Int>,
    badgeShowCount: Boolean,
    badgeScale: Float,
    onAppClick: (AppItem) -> Unit,
    /** A held app with its bounds in the root of the launcher's own window, where its menu is placed. */
    onAppLongClick: (AppItem, Rect) -> Unit,
    onDismiss: () -> Unit,
) {
    val windowSize = LocalWindowInfo.current.containerSize
    // The launcher's own window, read outside the card's: an app's menu is anchored in this one's root.
    val hostView = LocalView.current
    // Anchored like the app menu: below a tile in the upper half of the window, above one lower down.
    val preferAbove = bounds.center.y > windowSize.height / 2
    val anchor = IntOffset(bounds.center.x.roundToInt(), (if (preferAbove) bounds.top else bounds.bottom).roundToInt())
    val width = with(LocalDensity.current) { minOf(FOLDER_CARD_WIDTH, windowSize.width.toDp() - 16.dp) }
    // The grid's rule: the icon shrinks to its cell when the icon-size setting would overflow it.
    val iconSize = iconSizeForCell((width - 16.dp) / columns, 56.dp * LocalIconScale.current * style.iconScale)
    // The drawer's palette (the user's colour) for the card AND its texts: the popup is its own window, where the
    // system palette would otherwise paint a light card under this palette's light text (round 11).
    val palette = folderCardPalette(LocalExpressivePalette.current, style, backdrop)
    // Every row is one height (a name's lines are reserved whether it wraps or not), so the list can show
    // whole rows only: never an icon without its name at the card's edge.
    val labelScale = LocalAppLabelScale.current
    val labelLines = LocalAppLabelLines.current
    val rowHeightPx = with(LocalDensity.current) {
        appRowHeightPx(iconSize, style.showLabels, labelScale, labelFontFactor(fontScale), labelLines, verticalPadding = 10.dp * style.spacing)
    }
    val scroll = rememberScrollState()
    // A selected colour equal to the theme surface would otherwise receive its elevation tint.
    val useTonalElevation = style.backgroundColor == null && style.backgroundOpacity == 1f && LocalTonalElevationEnabled.current
    CompositionLocalProvider(LocalTonalElevationEnabled provides useTonalElevation) { AnchoredPopupCard(
        anchor = anchor, preferAbove = preferAbove, onDismiss = onDismiss, width = width, palette = palette,
        // The title stays in place and the apps scroll under it.
        scrolls = false,
    ) { LongPressDelay {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp)
                .testTag(DRAWER_FOLDER_CARD_TAG),
        ) {
            Text(
                text = folder.name,
                style = MaterialTheme.typography.titleMedium,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            if (folder.apps.isEmpty()) {
                Text(
                    text = stringResource(R.string.folder_card_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.dim,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            Column(
                Modifier
                    .testTag(DRAWER_FOLDER_ROWS_TAG)
                    .weight(1f, fill = false)
                    .wholeRows { rowHeightPx }
                    // Whole rows give no sign of the rows under them: the thumb does.
                    .scrollThumb(scroll, palette.dim)
                    .verticalScroll(scroll),
            ) {
            folder.apps.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { app ->
                        val placed = remember(app.key) { Ref<LayoutCoordinates>() }
                        AppIcon(
                            appItem = app,
                            labelColor = style.labelColor?.let(::Color) ?: palette.text,
                            iconSize = iconSize,
                            showLabel = style.showLabels,
                            reserveLabelLines = true,
                            badgeCount = badges[app.badgeKey] ?: 0,
                            badgeShowCount = badgeShowCount,
                            badgeScale = badgeScale,
                            modifier = Modifier
                                .weight(1f)
                                .onGloballyPositioned { placed.value = it }
                                .combinedClickable(
                                    onClick = { onAppClick(app) },
                                    // Where the app is at the hold, not where it was laid out: the card scrolls.
                                    onLongClick = {
                                        placed.value?.takeIf { it.isAttached }
                                            ?.let { onAppLongClick(app, it.boundsInRootOf(hostView)) }
                                    },
                                )
                                .padding(vertical = 10.dp * style.spacing, horizontal = 4.dp),
                        )
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            }
        }
    } } }
}

/** The test tag of the grid of apps in a drawer folder's editor. */
internal const val DRAWER_FOLDER_MEMBERS_TAG = "drawer-folder-members"

/** The apps of a drawer folder in its editor: a tap opens one, a hold takes it out of the folder. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DrawerFolderMembers(
    apps: List<AppItem>,
    columns: Int,
    badges: Map<String, Int>,
    badgeShowCount: Boolean,
    badgeScale: Float,
    onAppClick: (AppItem) -> Unit,
    onRemoveApp: (AppItem) -> Unit,
) {
    // Every row is one height (a name's lines are reserved whether it wraps or not) and the grid is three
    // of them tall at most, whatever the text size: it never ends between an icon and its name.
    val iconSize = 56.dp
    val labelScale = LocalAppLabelScale.current
    val labelLines = LocalAppLabelLines.current
    val rowHeightPx = with(LocalDensity.current) {
        appRowHeightPx(iconSize, showLabel = true, labelScale, labelFontFactor(fontScale), labelLines, verticalPadding = 10.dp)
    }
    val gridState = rememberLazyGridState()
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = gridState,
        modifier = Modifier
            .testTag(DRAWER_FOLDER_MEMBERS_TAG)
            .fillMaxWidth()
            // Three rows, counted in rows of pixels: as a height in dp it was a pixel short of the third at a
            // density of 1.5, and two rows showed.
            .wholeRows(maxRows = 3) { rowHeightPx }
            // Whole rows give no sign of the rows under them: the thumb does.
            .scrollThumb(gridState, columns, MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
        items(items = apps, key = { it.key }) { app ->
            AppIcon(
                appItem = app,
                labelColor = MaterialTheme.colorScheme.onSurface,
                iconSize = iconSize,
                showLabel = true,
                reserveLabelLines = true,
                badgeCount = badges[app.badgeKey] ?: 0,
                badgeShowCount = badgeShowCount,
                badgeScale = badgeScale,
                modifier = Modifier
                    .combinedClickable(
                        onClick = { onAppClick(app) },
                        onLongClick = { onRemoveApp(app) },
                    )
                    .padding(vertical = 10.dp, horizontal = 4.dp),
            )
        }
    }
}

/**
 * These bounds in the root of [host], the launcher's own window, for coordinates laid out in another window (a
 * folder's card): the menus are placed in the launcher's window, and a card's own root starts at the card.
 */
private fun LayoutCoordinates.boundsInRootOf(host: View): Rect {
    val hostOnScreen = IntArray(2).also(host::getLocationOnScreen)
    val origin = Offset(hostOnScreen[0].toFloat(), hostOnScreen[1].toFloat())
    return Rect(
        topLeft = localToScreen(Offset.Zero) - origin,
        bottomRight = localToScreen(Offset(size.width.toFloat(), size.height.toFloat())) - origin,
    )
}

/** The folder editor sheet: rename, member apps (tap launches, long-press removes), add apps, sort them
 *  A-Z, delete (asked first) and, when the order is the user's ([onMove] given), a step earlier or later
 *  among the folders. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun DrawerFolderSheet(
    folder: DrawerFolderUi,
    candidateApps: List<AppItem>,
    /** Icons per row of the member grid (Settings > Folders > Folder columns). */
    columns: Int,
    badges: Map<String, Int>,
    badgeShowCount: Boolean,
    badgeScale: Float,
    onRename: (String) -> Unit,
    onSetIcon: (CustomIcon?) -> Unit,
    onAppClick: (AppItem) -> Unit,
    onRemoveApp: (AppItem) -> Unit,
    onAddApps: (List<String>) -> Unit,
    /** "Sort A-Z" (issue #32): the folder's apps into the order of their names, once. */
    onSortByName: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    onMove: ((by: Int) -> Unit)? = null,
    canMoveEarlier: Boolean = false,
    canMoveLater: Boolean = false,
) {
    var showAdd by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    // The sheet is its own window: re-apply the long-press delay setting for the members' long-press.
    ModalBottomSheet(onDismissRequest = onDismiss) { LongPressDelay {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            var name by remember(folder.id) { mutableStateOf(folder.name) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The folder's icon: a tap picks another (Nova and Lawnchair let folders have one).
                FolderIconButton(
                    icon = folder.icon,
                    // The name field beside it speaks the name: the preview needs no description.
                    preview = { icon, size -> DrawerFolderGlyph(folder, icon, size, spokenName = null) },
                    onPick = onSetIcon,
                )
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; onRename(it) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.folder_name_label)) },
                    modifier = Modifier.weight(1f),
                )
            }
            if (folder.apps.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.folder_remove_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                DrawerFolderMembers(folder.apps, columns, badges, badgeShowCount, badgeScale, onAppClick, onRemoveApp)
            }
            Spacer(Modifier.height(12.dp))
            // What fills and orders the folder on one line, what removes it on a line of its own, as in a home
            // folder's editor: three buttons side by side do not fit a narrow phone in every language.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { showAdd = true }) { Text(stringResource(R.string.folder_add_apps)) }
                // Issue #32. With fewer than two apps there is no order to put them in.
                if (folder.apps.size > 1) {
                    TextButton(onClick = onSortByName) { Text(stringResource(R.string.folder_sort_by_name)) }
                }
            }
            TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.folder_delete)) }
            // A row of its own: beside the two text buttons the chevrons overflowed the sheet in
            // Finnish and French (and in English at a large font scale).
            if (onMove != null) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.folder_move_label),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onMove(-1) }, enabled = canMoveEarlier) {
                        Icon(painterResource(LauncherIcons.ChevronLeft), contentDescription = stringResource(R.string.folder_move_earlier))
                    }
                    IconButton(onClick = { onMove(1) }, enabled = canMoveLater) {
                        Icon(painterResource(LauncherIcons.ChevronRight), contentDescription = stringResource(R.string.folder_move_later))
                    }
                }
            }
        }
    } }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.folder_delete_title)) },
            text = { Text(stringResource(R.string.folder_delete_text, folder.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDelete()
                    },
                ) { Text(stringResource(R.string.folder_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.folder_cancel)) }
            },
        )
    }
    if (showAdd) OpaqueDrawerSurface {
        AddAppsDialog(
            apps = candidateApps,
            title = stringResource(R.string.folder_add_apps),
            searchHint = stringResource(R.string.app_drawer_search_hint),
            noResults = stringResource(R.string.search_no_results),
            addLabel = stringResource(R.string.folder_add),
            cancelLabel = stringResource(R.string.folder_cancel),
            onConfirm = { picked ->
                onAddApps(picked.map { it.key })
                showAdd = false
            },
            onDismiss = { showAdd = false },
        )
    }
}

/** Quick access to personal apps. The alphabetical grid still holds every app on the card. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FrequentAppsCard(
    apps: List<AppItem>,
    columns: Int,
    badges: Map<String, Int>,
    badgeShowCount: Boolean,
    badgeScale: Float,
    showLabels: Boolean,
    iconSize: Dp,
    onAppClick: (AppItem) -> Unit,
    /** A held app and its bounds, for its menu. */
    onAppLongClick: (AppItem, Rect) -> Unit,
    newest: Boolean = false,
) {
    LocalCardComposition.current?.let { observe -> androidx.compose.runtime.SideEffect(observe) }
    val p = LocalExpressivePalette.current
    Surface(
        color = p.surfaceHi,
        shape = RoundedCornerShape(20.dp),
        shadowElevation = p.shadow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = CardPadding)
            .testTag(DRAWER_FREQUENT_TAG),
    ) {
        var secondVisible by remember { mutableStateOf(true) }
        var secondFocused by remember { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        LaunchedEffect(secondVisible, secondFocused) {
            if (!secondVisible && secondFocused) focus.clearFocus()
        }
        // An unplaced row can still have semantics at its previous coordinates.
        val secondRow = Modifier
            .then(if (secondVisible) Modifier else Modifier.clearAndSetSemantics {})
            .focusProperties { onEnter = { if (!secondVisible) cancelFocusChange() } }
            .onFocusChanged { secondFocused = it.hasFocus }
            .onPreviewKeyEvent { !secondVisible && it.key.isButtonKey }
            .focusGroup()
        Layout(modifier = Modifier.padding(horizontal = 8.dp, vertical = CardPadding), content = {
            Text(
                text = stringResource(if (newest) R.string.drawer_new_apps else R.string.drawer_frequent_apps),
                color = p.dim,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
            )
            apps.chunked(columns).forEachIndexed { index, row ->
                Row(modifier = Modifier.fillMaxWidth().then(if (index == 0) Modifier else secondRow)) {
                    row.forEach { app ->
                        var bounds by remember(app.key) { mutableStateOf(Rect.Zero) }
                        // On the card's own solid surface: the palette's text, not the see-through drawer's.
                        AppIcon(
                            appItem = app,
                            labelColor = p.text,
                            showLabel = showLabels,
                            iconSize = iconSize,
                            badgeCount = badges[app.badgeKey] ?: 0,
                            badgeShowCount = badgeShowCount,
                            badgeScale = badgeScale,
                            modifier = Modifier
                                .weight(1f)
                                .onGloballyPositioned { bounds = it.boundsInRoot() }
                                .combinedClickable(
                                    onClick = { onAppClick(app) },
                                    onLongClick = { onAppLongClick(app, bounds) },
                                )
                                .padding(vertical = 4.dp, horizontal = 2.dp),
                        )
                    }
                    // Keep icons aligned to the leftmost columns when fewer than a full row are used.
                    if (row.size < columns) {
                        Spacer(Modifier.weight((columns - row.size).toFloat()))
                    }
                }
            }
        }) { children, constraints ->
            // The parents have deducted all padding already. Measure whole rows at their
            // natural height and let the parent omit the entire card if even one cannot fit.
            val parts = children.map { it.measure(constraints.copy(minHeight = 0, minWidth = 0, maxHeight = Constraints.Infinity)) }
            val bothFit = parts.sumOf { it.height } <= constraints.maxHeight
            secondVisible = parts.size > 2 && bothFit
            val shown = when {
                bothFit -> parts
                parts.take(2).sumOf { it.height } <= constraints.maxHeight -> parts.take(2)
                else -> emptyList()
            }
            layout(constraints.maxWidth, shown.sumOf { it.height }) {
                var y = 0
                for (part in shown) {
                    part.placeRelative(0, y)
                    y += part.height
                }
            }
        }
    }
}

/** The drawer app-grid cell, shared by the idle and searching layouts. */
internal fun LazyGridScope.appCells(
    apps: List<AppItem>,
    badges: Map<String, Int>,
    badgeShowCount: Boolean,
    badgeScale: Float,
    showLabels: Boolean,
    iconSize: Dp,
    onAppClick: (AppItem) -> Unit,
    onAppLongClick: (AppItem, Rect) -> Unit,
    dragController: HomeDragController,
    onDragOutStart: () -> Unit,
    onDropOnHome: (AppItem, Int, Int, Int) -> Unit,
    onDropOnDock: (AppItem, DockTarget) -> Unit,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback,
    locked: Boolean,
    /** False for apps that stay where they are (the private ones): a hold opens the menu and lifts nothing. */
    liftable: Boolean = true,
    /** A small lock on each icon: private matches among a search's results. */
    privateMark: Boolean = false,
    /** The private apps' own icon tokens; null = the shared ones every other icon reads. */
    iconEpochs: IconEpochs? = null,
) {
    items(items = apps, key = { it.key }, contentType = { "app" }) { app ->
        if (iconEpochs == null) {
            DrawerAppCell(app, badges, badgeShowCount, badgeScale, showLabels, iconSize, onAppClick, onAppLongClick,
                dragController, onDragOutStart, onDropOnHome, onDropOnDock, haptics, locked, liftable, privateMark)
        } else {
            // A private app's icon is asked for under its own token: its update moves that one, never the shared
            // token of its package (which is the personal twin's). The icon pack's generation still applies.
            val shared = LocalIconEpochs.current
            val own = remember(shared.global, iconEpochs) { iconEpochs.copy(global = shared.global + iconEpochs.global) }
            CompositionLocalProvider(LocalIconEpochs provides own) {
                DrawerAppCell(app, badges, badgeShowCount, badgeScale, showLabels, iconSize, onAppClick, onAppLongClick,
                    dragController, onDragOutStart, onDropOnHome, onDropOnDock, haptics, locked, liftable, privateMark)
            }
        }
    }
}

/**
 * One app tile of the drawer grid, shared by the Personal grid (among the folders), the Work grid
 * and the search results: a tap launches, a long-press lifts into the shared drag controller.
 */
@Composable
private fun DrawerAppCell(
    app: AppItem,
    badges: Map<String, Int>,
    badgeShowCount: Boolean,
    badgeScale: Float,
    showLabels: Boolean,
    iconSize: Dp,
    onAppClick: (AppItem) -> Unit,
    onAppLongClick: (AppItem, Rect) -> Unit,
    dragController: HomeDragController,
    onDragOutStart: () -> Unit,
    onDropOnHome: (AppItem, Int, Int, Int) -> Unit,
    onDropOnDock: (AppItem, DockTarget) -> Unit,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback,
    locked: Boolean,
    liftable: Boolean = true,
    privateMark: Boolean = false,
) {
    // The gesture below lives as long as the key (a label or icon change does not restart it)
    // and must act on the app as it is NOW: with the first touch's item, Edit opened a second
    // time showed the old icon and saving a name wiped a picture picked a moment earlier.
    val currentApp by rememberUpdatedState(app)
    val currentOnDragOutStart by rememberUpdatedState(onDragOutStart)
    val currentClick by rememberUpdatedState(onAppClick)
    val currentLongClick by rememberUpdatedState(onAppLongClick)
    // [bounds] anchors the popup and is clipped by the grid; [origin] is the cell's real top-left,
    // which a cell half scrolled under the grid's top edge still needs for the finger's position.
    var bounds by remember { mutableStateOf(Rect.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    AppIcon(
        appItem = app,
        labelColor = drawerLabelColor(LocalDrawerLabelColor.current, MaterialTheme.colorScheme.onSurface),
        showLabel = showLabels,
        iconSize = iconSize,
        badgeCount = badges[app.badgeKey] ?: 0,
        badgeShowCount = badgeShowCount,
        badgeScale = badgeScale,
        // The lock, and what it says to a screen reader: the space's name, as its search row has it.
        privateMark = if (privateMark) stringResource(R.string.private_space_entry) else null,
        modifier = Modifier
            .onGloballyPositioned { bounds = it.boundsInRoot(); origin = it.positionInRoot() }
            .keyClickable(onClick = { currentClick(currentApp) }, onLongClick = { currentLongClick(currentApp, bounds) })
            // The tap and the menu as actions too, for whoever cannot make the pointer gesture: a screen
            // reader lists them, and nothing else told it that the app has a menu.
            .semantics(mergeDescendants = true) {
                onClick { currentClick(currentApp); true }
                onLongClick { currentLongClick(currentApp, bounds); true }
            }
            // One unified gesture (like Workspace/Dock) but non-consuming until the
            // long-press fires, so a quick drag still scrolls the grid: quick tap
            // launches; a still long-press lifts → drag out to home/dock, or with no
            // movement opens the long-press menu.
            .pointerInput(app.key, locked, liftable) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val slop = viewConfiguration.touchSlop
                    // 0 = long-press (timed out still), 1 = tap, 2 = scroll/abandon.
                    var outcome = 0
                    // The lift starts where the finger is when the hold completes.
                    var holdPos = down.position
                    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val c = ev.changes.firstOrNull { it.id == down.id }
                            if (c == null) {
                                outcome = 2
                                return@withTimeoutOrNull
                            }
                            if (!c.pressed) {
                                outcome = 1
                                return@withTimeoutOrNull
                            }
                            // Don't consume: let the LazyGrid scroll a quick drag. Vertical travel
                            // past the slop is that scroll; a sideways roll ends the hold once
                            // the finger leaves the icon.
                            if (c.isConsumed ||
                                abs(c.position.y - down.position.y) > slop ||
                                !IconPress.staysOnIcon(c.position, size, slop)
                            ) {
                                outcome = 2
                                return@withTimeoutOrNull
                            }
                            holdPos = c.position
                            // The Personal / Work pager claims a sideways swipe in the Main pass
                            // AFTER this child, and the page then follows the finger, so the
                            // pointer never leaves the icon: only the Final pass shows the claim
                            // (the same rule as awaitIconPress in core/ui). Without it a flick
                            // between the tabs launched the app under the finger.
                            awaitPointerEvent(PointerEventPass.Final)
                            if (c.isConsumed) {
                                outcome = 2
                                return@withTimeoutOrNull
                            }
                        }
                    }
                    when (outcome) {
                        1 -> {
                            currentClick(currentApp)
                            return@awaitEachGesture
                        }
                        2 -> return@awaitEachGesture
                    }
                    // An app that stays where it is: the hold only opens its menu. A private one always; on a
                    // locked desktop every app (no drag-out; the menu has the rows that change nothing on the
                    // desktop, issue #30, a follow-up).
                    if (locked || !liftable) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        currentLongClick(currentApp, bounds)
                        // The finger that opened the menu is still down: its moves are taken until it
                        // rises, or the grid scrolled under the menu, away from where the menu points.
                        awaitHoldRelease(down.id)
                        return@awaitEachGesture
                    }
                    // LONG PRESS → lift into the shared controller (drawer source).
                    // The finger's root position is the icon's [bounds] top-left
                    // (captured while the drawer is open) plus the pointer's local
                    // position. The drawer is hidden with alpha (not translated) during
                    // the drag, so its local coordinate space stays put and this stays
                    // accurate.
                    val token = Any()
                    if (!dragController.start(currentApp, DragSource.Drawer, origin + holdPos, token)) {
                        return@awaitEachGesture
                    }
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    // The menu opens now, by the icon, under the still-held finger (issue #12);
                    // pulling the icon on closes it (DismissWhenDragMoves) and the drag goes on.
                    currentLongClick(currentApp, bounds)
                    val dragStartPx = IconPress.DragStartThreshold.toPx()
                    try {
                        val completed = drag(down.id) { change ->
                            change.consume()
                            if (!dragController.owns(token)) return@drag
                            // Only commit to a drag-out once the finger is pulled past the
                            // drag-start threshold — otherwise a still long-press (with finger
                            // jitter) would collapse the drawer instead of just showing the menu.
                            if (!dragController.moving &&
                                IconPress.startsDrag(change.position, holdPos, dragStartPx)
                            ) {
                                dragController.beginMove()
                                currentOnDragOutStart()
                            }
                            if (dragController.moving) {
                                dragController.update(origin + change.position)
                            }
                        }
                        // Nothing on release once HOME cancelled the lift.
                        val live = completed && dragController.owns(token)
                        if (live && dragController.moving) {
                            val root = dragController.rootPosition
                            when {
                                dragController.isOverDock(root) && dragController.dockAccepts(root) ->
                                    onDropOnDock(currentApp, dragController.dockTargetAt(root))
                                dragController.isOverGrid(root) -> {
                                    val (page, cx, cy) = dragController.cellAt(root)
                                    onDropOnHome(currentApp, page, cx, cy)
                                }
                            }
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                        // A still release leaves the menu, opened at the lift, as it is.
                    } finally {
                        // Reset even on cancellation (node disposed / pointerInput restarted),
                        // mirroring Workspace's local-drag path, so a dead gesture can't leave
                        // the shared controller lifted.
                        dragController.stop(token)
                    }
                }
            }
            .padding(vertical = 10.dp, horizontal = 4.dp),
    )
}

@Composable
private fun CalcResultCard(calc: SearchResult.Calculation, onCopy: () -> Unit) {
    val p = LocalExpressivePalette.current
    ExpressiveCard(onClick = onCopy) {
        Text("${calc.expression} = ", color = p.dim, fontSize = 18.sp)
        Text(calc.result, color = p.accent, fontSize = 22.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    }
}

@Composable
private fun ContactResultRow(contact: SearchResult.Contact) {
    val context = LocalContext.current
    val p = LocalExpressivePalette.current
    val callDesc = stringResource(R.string.search_contact_call)
    val messageDesc = stringResource(R.string.search_contact_message)
    ExpressiveCard(onClick = {
        runCatching {
            context.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(contact.lookupUri))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }) {
        // Avatar is decorative here — the contact name provides the accessible label.
        ContactAvatar(name = contact.name, photoUri = contact.photoUri)
        Text(contact.name, color = p.text, fontSize = 16.sp,
            modifier = Modifier.weight(1f).padding(start = 14.dp))
        if (contact.number != null) {
            IconButton(onClick = {
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_DIAL,
                            android.net.Uri.fromParts("tel", contact.number, null))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }) { Icon(painter = painterResource(LauncherIcons.Call), contentDescription = callDesc, tint = p.accent) }
            IconButton(onClick = {
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_SENDTO,
                            android.net.Uri.fromParts("smsto", contact.number, null))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }) { Icon(painter = painterResource(LauncherIcons.Message), contentDescription = messageDesc, tint = p.accent) }
        }
    }
}
