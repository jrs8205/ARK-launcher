package org.arkikeskus.launcher.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.arkikeskus.launcher.feature.appdrawer.AppDrawerScreen
import org.arkikeskus.launcher.feature.home.FolderChild
import org.arkikeskus.launcher.feature.home.FolderIcon
import org.arkikeskus.launcher.model.LauncherSettings
import org.arkikeskus.launcher.feature.home.HomeScreen
import org.arkikeskus.launcher.feature.home.drawnDockIds
import org.arkikeskus.launcher.feature.home.HomeUiState
import org.arkikeskus.launcher.ui.component.AppIcon
import org.arkikeskus.launcher.ui.component.LocalIconPack
import org.arkikeskus.launcher.ui.component.LocalIconShape
import org.arkikeskus.launcher.ui.component.LocalIconScale
import org.arkikeskus.launcher.ui.component.LocalThemeAllIcons
import org.arkikeskus.launcher.ui.component.LocalThemedIcons
import kotlin.math.roundToInt

/**
 * Hosts the launcher surface: the home screen with the app drawer as a **finger-following** slide-up
 * overlay. A swipe up on home drives [progress] (0 = closed, 1 = open) so the drawer tracks the
 * finger; releasing flings/settles to the nearest end. A pull-down at the top of the drawer (or BACK
 * / HOME) closes it. [onOpenSettings] is a long-press on home / the launcher's own drawer icon.
 *
 * This is also the launcher's drag layer: it owns the shared [HomeDragController] and draws the single
 * floating icon above every surface, so an icon can be dragged from the dock, the home grid, **or the
 * app drawer** onto any of them. Dragging an app out of the drawer slides the drawer closed (so home
 * is visible to drop onto) while keeping the drawer composed, so the in-flight gesture isn't cancelled.
 */
@Composable
fun LauncherShell(
    frame: HomeUiState?,
    settings: LauncherSettings,
    onManageProfiles: () -> Unit,
    homeSignals: Flow<Boolean>,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    homeLayout: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val shellViewModel = hiltViewModel<LauncherShellViewModel>()
    val iconStyle = IconStyle(settings.iconPackPackage, settings.useThemedIcons, settings.iconScale, settings.themeAllIcons, settings.iconShape)
    val longPressScale = settings.longPressScale
    val drawerBlur = DrawerBlur(settings.blurBehindDrawer, settings.drawerBlurStrength)
    val picture by shellViewModel.drawerPicture.collectAsStateWithLifecycle()
    val statusBars = statusBarSettings(settings, picture)
    val headsUpActive by shellViewModel.headsUpActive.collectAsStateWithLifecycle()
    val wallpaper = rememberWallpaperLook(settings.lastHomeWallpaper)
    LaunchedEffect(wallpaper) {
        var saved = settings.lastHomeWallpaper
        snapshotFlow { wallpaper.look }.collect { look ->
            if (look != saved) {
                shellViewModel.rememberWallpaper(look)
                saved = look
            }
        }
    }
    val wallpaperDarkText = wallpaper.state
    // Full-screen surfaces over home (the widget picker, the first-run intro) report what is behind the bars.
    val barCovers = remember { SystemBarCovers() }
    // Bounds keep a high-initial-velocity settle (the fling-carried spring below) from overshooting
    // past the ends — an overshoot past 1 would briefly translate the drawer above the screen top.
    val progress = remember { Animatable(0f).apply { updateBounds(0f, 1f) } }
    var shellHeightPx by remember { mutableFloatStateOf(1f) }
    var shellOrigin by remember { mutableStateOf(Offset.Zero) }
    val settleSpring = spring<Float>(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)

    // The shared drag state. Created here so both the home screen and the app drawer feed the same
    // controller and the floating icon below can travel between them.
    val dragController = rememberHomeDragController()
    var isDraggingDrawer by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableStateOf(0f) }
    val currentProgress by remember {
        derivedStateOf { if (isDraggingDrawer) dragProgress else progress.value }
    }

    val drawerOpen by remember { derivedStateOf { currentProgress > 0.001f } }
    // While an app is being dragged out of the drawer, keep the drawer composed even after it has
    // slid shut — otherwise removing it from composition would cancel the in-progress drag gesture.
    // Keyed on [moving] (not [isDragging]): a still long-press only lifts (menu), and must NOT fade
    // the drawer — otherwise it flashes out and back when the menu opens.
    val draggingFromDrawer by remember {
        derivedStateOf { dragController.moving && dragController.source == DragSource.Drawer }
    }
    val drawerMounted by remember { derivedStateOf { drawerOpen || draggingFromDrawer } }
    // Smoothly cross-fade the drawer out as a drag-out begins (instead of a hard cut), then reset.
    val dragOutAlpha = remember { Animatable(1f) }
    LaunchedEffect(draggingFromDrawer) {
        if (draggingFromDrawer) dragOutAlpha.animateTo(0f, tween(durationMillis = 180))
        else dragOutAlpha.snapTo(1f)
    }

    // A drag can reach 100% before release. Only an animation that finishes open can request input.
    var settledOpen by remember { mutableStateOf(false) }
    // The single in-flight drawer-progress coroutine (a drag snapTo or a settle animateTo). Each new
    // drag/settle cancels the previous one, so a fast finger flick can't pile up competing snapTo/
    // animateTo jobs that make the drawer lag behind the finger.
    var dragJob by remember { mutableStateOf<Job?>(null) }
    // A drawer icon's Widgets row: the home screen opens its picker on this package once the drawer is away.
    var showWidgetsFor by remember(settings.homeProfileId) { mutableStateOf<String?>(null) }

    val openingFeedback = remember { DrawerOpeningFeedback() }
    val view = LocalView.current
    fun openingDecided(target: Float) {
        if (openingFeedback.decide(target == 1f, settings.drawerOpenHaptic)) {
            view.performHapticFeedback(drawerOpeningTick(Build.VERSION.SDK_INT))
        }
    }

    fun animateProgress(target: Float) {
        openingDecided(target)
        isDraggingDrawer = false
        dragJob?.cancel()
        settledOpen = false
        dragJob = scope.launch {
            progress.animateTo(target, settleSpring)
            settledOpen = target == 1f
        }
    }

    fun dragDrawer(dyPx: Float) {
        if (!isDraggingDrawer) {
            settledOpen = false
            isDraggingDrawer = true
            dragProgress = progress.value
            openingFeedback.beginDrag(dragProgress)
        }
        // Swipe up (negative dy) increases progress; clamp to [0, 1].
        val target = (dragProgress - dyPx / shellHeightPx).coerceIn(0f, 1f)
        dragProgress = target
        dragJob?.cancel()
        dragJob = scope.launch { progress.snapTo(target) }
    }

    fun settleDrawer(velocityPxPerSec: Float) {
        val currentVal = if (isDraggingDrawer) dragProgress else progress.value
        isDraggingDrawer = false
        // Launcher3-style: a fling (release speed past the threshold) snaps to the direction of the
        // fling regardless of distance; otherwise settle by how far it was dragged. Velocity is px/s.
        val flingThreshold = 600f
        val target = when {
            velocityPxPerSec < -flingThreshold -> 1f // fast up → open
            velocityPxPerSec > flingThreshold -> 0f  // fast down → close
            else -> if (currentVal > 0.4f) 1f else 0f
        }
        openingDecided(target)
        dragJob?.cancel()
        dragJob = scope.launch {
            progress.snapTo(currentVal)
            // Carry the finger's release velocity into the spring (converted to progress units/s;
            // downward px velocity = negative progress velocity). Starting the spring from rest made a
            // fling-to-close visibly hesitate before accelerating — the "drawer lags coming down" feel.
            progress.animateTo(target, settleSpring, initialVelocity = -velocityPxPerSec / shellHeightPx)
            settledOpen = target == 1f
        }
    }

    LaunchedEffect(homeSignals) {
        homeSignals.collect { animateProgress(0f) }
    }

    // The long-press delay setting wraps the whole shell: the home screen, the dock, folders, the
    // drawer and widgets all read their hold timeout from LocalViewConfiguration.
    // The system bars' glyphs follow what is behind them: the wallpaper, ARK's own bar or the drawer.
    val barGlyphs = rememberSystemBarGlyphs(
        progress = { currentProgress },
        heightPx = { shellHeightPx },
        covers = barCovers,
        ownBarShown = statusBars.ownBarShown,
        systemBarHidden = statusBars.systemBarHidden,
        scrimOpacity = statusBars.scrimOpacity,
        headsUpActive = headsUpActive,
        wallpaperDarkText = wallpaperDarkText,
        wallpaperColor = wallpaper.color,
        drawerSurface = statusBars.drawerSurface,
        drawerPicture = statusBars.drawerPicture,
        glassOpacity = statusBars.glassOpacity,
    )
    SystemBarContrast(barGlyphs)
    // The wallpaper behind the window softens as the drawer rises (opt-in, Android 12 and newer).
    DrawerWallpaperBlur(enabled = drawerBlur.enabled, strength = drawerBlur.strength, progress = { currentProgress })

    LongPressDelay(longPressScale) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .onSizeChanged { shellHeightPx = it.height.toFloat().coerceAtLeast(1f) }
                .onGloballyPositioned { shellOrigin = it.positionInRoot() },
        ) {
            CompositionLocalProvider(LocalSystemBarCovers provides barCovers) {
                HomeScreen(
                    uiState = frame,
                    wallpaper = wallpaper.look,
                    onManageProfiles = onManageProfiles,
                    onOpenDrawer = { animateProgress(1f) },
                    onDrawerDrag = { dragDrawer(it) },
                    onDrawerSettle = { settleDrawer(it) },
                    onDrawerCancel = { animateProgress(0f) },
                    onOpenSettings = onOpenSettings,
                    homeSignals = homeSignals,
                    drawerOpen = drawerOpen,
                    dragController = dragController,
                    showWidgetsFor = showWidgetsFor,
                    onShowWidgetsHandled = { showWidgetsFor = null },
                    // Home's icons and widgets fade out as the drawer rises (DrawerEdge.kt), so a see-through
                    // drawer shows only the wallpaper behind it; read at draw time only. The layer's alpha
                    // leaves pointer input alone: home's gestures keep working under it. ModulateAlpha fades
                    // each draw call in place instead of rendering the whole of home into an offscreen buffer
                    // on every frame of the rise (that buffer made the drag stutter on a Pixel 8a).
                    modifier = homeLayout
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = homeContentAlpha(currentProgress)
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        },
                )
            }

            // Home dims as the drawer rises over it (DrawerEdge.kt): a layer of its own, so the dim stays on
            // the wallpaper once home's content has faded; read at draw time only. No pointer input, so
            // touches pass through to home.
            Spacer(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val scrim = drawerScrimAlpha(currentProgress)
                        if (scrim > 0f) drawRect(Color.Black.copy(alpha = scrim))
                    },
            )

            // Light system-bar glyphs on home get a soft dark gradient behind them (SystemBarContrast.kt).
            HomeTopScrim(
                shown = homeTopScrimShown(
                    statusBars.ownBarShown,
                    statusBars.systemBarHidden,
                    // The bars as they really are (SystemBarContrast's ownBarVisible): a kept or heads-up
                    // revealed system bar over a blanked own bar gets the gradient too.
                    statusBarPx = WindowInsets.statusBars.getTop(density).toFloat(),
                    headsUpActive = headsUpActive,
                    // A wallpaper with the hint has dark glyphs on home whatever else is on it: never a gradient.
                    wallpaperSupportsDarkText = wallpaperDarkText.value,
                    covered = barCovers.coverIsLight != null,
                ),
                progress = { currentProgress },
                heightPx = { shellHeightPx },
                // Otherwise the gradient follows the glyphs as they are now, read when it draws: the glass can
                // make them dark at rest and fade away under the rising drawer, and the gradient is back then.
                lightGlyphs = { !barGlyphs.darkStatus.value },
            )

            // Always compose AppDrawerScreen at fillMaxSize to keep it pre-composed, pre-measured, and pre-laid out.
            // When closed, it is translated completely off-screen (translationY = size.height).
            // Compose's pointer input system respects the graphicsLayer transform, so it will not block pointer events for the HomeScreen.
            AppDrawerScreen(
                shownHomeProfile = settings.homeProfileId,
                shownDockIds = rememberDrawnDockIds(frame, settings.homeProfileId),
                onClose = { animateProgress(0f) },
                onDrawerDrag = { dragDrawer(it) },
                onDrawerSettle = { settleDrawer(it) },
                onOpenSettings = {
                    animateProgress(0f)
                    onOpenSettings()
                },
                onShowWidgets = { app ->
                    animateProgress(0f)
                    showWidgetsFor = app.packageName
                },
                dragController = dragController,
                homeSignals = homeSignals,
                // "In use" rather than raw openness: a drag-out snaps progress to 0 mid-gesture, and the
                // scroll-to-top reset must NOT fire then — it could dispose the dragged item's node and kill
                // the in-flight gesture. It runs when the drag completes (this flips false), drawer hidden.
                drawerOpen = drawerOpen || draggingFromDrawer,
                settledOpen = settledOpen,
                // What a see-through drawer lets through once open: the wallpaper's hint under the shell's dim
                // (the same model the system bars use, SystemBarContrast.kt), for the drawer's own text colour.
                behindLuminance = dimmedUnderDrawer(if (wallpaperDarkText.value) 1f else 0f, drawerScrimAlpha(1f)),
                // First movement of a drag-out reveals home/dock to drop onto. The drawer is hidden
                // with alpha rather than translated, so its (still-mounted) gesture keeps reporting
                // accurate local coordinates; progress is snapped shut so it's closed after the drop.
                onDragOutStart = {
                    openingFeedback.decide(open = false, enabled = false)
                    isDraggingDrawer = false
                    settledOpen = false
                    dragJob?.cancel()
                    dragJob = scope.launch { progress.snapTo(0f) }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (draggingFromDrawer) {
                            alpha = dragOutAlpha.value
                        } else {
                            val p = currentProgress
                            translationY = (1f - p) * size.height
                            // A soft top edge while it moves (DrawerEdge.kt): round corners and a shadow,
                            // squaring off as it opens so the open drawer fills the screen as before.
                            val corner = DRAWER_CORNER_RADIUS * drawerCornerFraction(p)
                            shape = RoundedCornerShape(topStart = corner, topEnd = corner)
                            clip = corner > 0.dp
                            shadowElevation = DRAWER_EDGE_ELEVATION.toPx() * drawerShadowFraction(p)
                        }
                    },
            )

            // Single floating icon for any in-progress drag (home, dock or drawer), drawn above every
            // surface so it can travel between them. Positioned by the finger's root coords.
            val dragged = dragController.draggedApp
            // A folder of the app drawer on its way to the home screen floats the same way.
            val draggedFolder = dragController.draggedDrawerFolder
            if ((dragged != null || draggedFolder != null) && dragController.moving) {
                // The floating icon follows the user's icon-size setting like the surfaces it travels between.
                val sizeDp = 56.dp * iconStyle.iconScale
                val halfPx = with(density) { (sizeDp / 2).toPx() }
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (dragController.rootPosition.x - shellOrigin.x - halfPx).roundToInt(),
                                (dragController.rootPosition.y - shellOrigin.y - halfPx).roundToInt(),
                            )
                        }
                        .size(sizeDp)
                        .graphicsLayer {
                            alpha = 0.92f
                            scaleX = 1.1f
                            scaleY = 1.1f
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    // Match the surfaces' icon style (the floating icon is a sibling of Home/Drawer, outside
                    // their CompositionLocal scopes, so without this it reverts to the plain system icon).
                    CompositionLocalProvider(
                        LocalIconPack provides iconStyle.iconPack,
                        LocalIconShape provides iconStyle.shape,
                        LocalThemedIcons provides iconStyle.themed,
                        LocalThemeAllIcons provides iconStyle.themeAll,
                        LocalIconScale provides iconStyle.iconScale,
                    ) {
                        if (dragged != null) {
                            AppIcon(
                                appItem = dragged,
                                labelColor = Color.White,
                                showLabel = false,
                                iconSize = 52.dp * iconStyle.iconScale,
                            )
                        } else if (draggedFolder != null) {
                            FolderIcon(
                                name = draggedFolder.name,
                                children = draggedFolder.apps.mapIndexed { index, app -> FolderChild.App(index.toLong(), app) },
                                showLabel = false,
                                badgeCount = 0,
                                badgeShowCount = false,
                                size = 52.dp * iconStyle.iconScale,
                                customIcon = draggedFolder.icon,
                            )
                        }
                    }
                }
            }
        }
    }

    BackHandler(enabled = drawerOpen) { animateProgress(0f) }
}

@Composable
internal fun rememberDrawnDockIds(frame: HomeUiState?, profile: Long): List<Long>? {
    val dock = frame?.takeIf { it.loaded && it.homeProfileId == profile }
    val ids = remember(dock?.dockEntries) { dock?.drawnDockIds }
    // A tile's label or picture can change while the drawer still addresses exactly the same rows.
    return remember(ids) { ids }
}
