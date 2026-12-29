package org.arkikeskus.launcher.data

import android.graphics.Rect
import android.content.pm.ShortcutInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.arkikeskus.launcher.data.di.ApplicationScope
import org.arkikeskus.launcher.model.AppItem
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppRepository @Inject constructor(
    private val source: LauncherAppsSource,
    private val settingsRepository: SettingsRepository,
    private val appUsageRepository: AppUsageRepository,
    profiles: WorkProfileRepository,
    private val privateSpace: PrivateSpaceRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val shortcutAccessRevision = MutableStateFlow(0)
    val shortcutAccess = shortcutAccessRevision.asStateFlow()
    private var lastPermission: Boolean? = null
    private var hasReadPermission = false

    /** Called on return to the foreground. Profile changes have their own signal below. */
    suspend fun refreshShortcutAccess() {
        val permission = withContext(Dispatchers.IO) { source.shortcutPermission() }
        // Startup already sweeps the layout. Later failed checks and recovery both need a refresh.
        val changed = hasReadPermission && (permission == null || permission != lastPermission)
        lastPermission = permission
        hasReadPermission = true
        if (changed) shortcutAccessRevision.update { it + 1 }
    }

    /** Visible ids only. A null value means draw the stored row without a live answer. */
    fun homeShortcuts(pkg: String, serial: Long, ids: Collection<String>, apps: List<AppItem>): Map<String, ShortcutInfo?> =
        source.homeShortcuts(pkg, serial, ids, apps)

    /**
     * All launchable apps, sorted by (effective) label, updating on install/remove/change. Any
     * user-chosen custom label (see [SettingsRepository.customLabels]) is applied over the system
     * label so it shows everywhere apps are rendered, and re-sorted to stay alphabetical; a picked
     * icon ([SettingsRepository.customIcons]) rides along the same way.
     *
     * Shared (Eagerly, replay 1): the upstream is a cold callbackFlow that registers a
     * LauncherApps.Callback and scans every profile's activities per collector — and this flow has
     * 3–4 permanent collectors (home, the two drawer combines, the notifications widget) plus a
     * `.first()` per search keystroke. Unshared, ONE package update on the device triggered 3–4
     * duplicate Binder scans and every search keystroke re-registered + re-scanned the world.
     * Eagerly (not WhileSubscribed) keeps the single callback registered for the process lifetime —
     * a HOME process — so package events (and their icon-epoch bumps) are never missed while
     * collectors are briefly detached.
     */
    val apps: Flow<List<AppItem>> = combine(
        // A profile added, removed or toggled is not a package event: re-query on its broadcast.
        source.appsFlow(reloadSignals = profiles.changes.onEach { shortcutAccessRevision.update { it + 1 } }),
        settingsRepository.customLabels,
        settingsRepository.customIcons,
    ) { apps, labels, icons ->
        val withIcons = if (icons.isEmpty()) apps else apps.map { a -> icons[a.key]?.let { a.copy(customIcon = it) } ?: a }
        if (labels.isEmpty()) {
            withIcons
        } else {
            withIcons
                .map { a -> labels[a.key]?.let { a.copy(label = it) } ?: a }
                .sortedBy { it.label.lowercase() }
        }
    }.shareIn(scope, SharingStarted.Eagerly, replay = 1)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val installTimes = settingsRepository.settings
        .map { if (it.showFrequentApps && it.newestApps) it.homeProfileId else null }
        .distinctUntilChanged()
        .flatMapLatest { profile ->
            if (profile == null) flowOf(null)
            else source.installTimes.map { dates -> dates?.let { profile to it } }
        }
        .stateIn(scope, SharingStarted.Lazily, null)

    /** See [LauncherAppsSource.packageEvents] (batches, for one collector). */
    val packageEvents: Flow<Set<String>> get() = source.packageEvents

    /** See [LauncherAppsSource.packageRemovals] (batches, for one collector). */
    val packageRemovals: Flow<Set<Pair<String, Long>>> get() = source.packageRemovals

    /** See [LauncherAppsSource.shortcutChanges] (batches, for one collector). */
    val shortcutChanges: Flow<Set<Pair<String, Long>>> get() = source.shortcutChanges

    /** See [LauncherAppsSource.isAppInstalled] (fail-safe: unknown → true). */
    fun isAppInstalled(packageName: String, userSerial: Long): Boolean =
        source.isAppInstalled(packageName, userSerial)

    /** Points the app keys kept in the settings (dock, hidden apps, custom labels, drawer folders,
     *  the left-swipe app) at an app's new launcher activity after it renamed or swapped it — see
     *  [renamedAppKeys]. Run once per launch, next to the home rows' sweep. */
    suspend fun followRenamedActivitiesInSettings() {
        try {
            val renames = withContext(Dispatchers.IO) {
                renamedAppKeys(settingsRepository.referencedAppKeys(), source)
            }
            settingsRepository.renameAppKeys(renames)
        } catch (e: IOException) {
            // A correction, made again at the next start: a settings store that cannot be read or written
            // right now leaves the keys as they are. Let go, this ended the home process at every start
            // (the caller is the home screen's first coroutine, and nothing there handles it).
        }
    }

    /** See [LauncherAppsSource.launchClassName]. */
    fun launchClassName(packageName: String, user: UserHandle): String? = source.launchClassName(packageName, user)

    /** Launches [appItem] (from [sourceBounds] with [options], see [LauncherAppsSource.launch]); on
     *  success, records the launch for the "most used" ranking (fire-and-forget). An app of the private
     *  space is never recorded, whoever starts it here: the ranking is written to the disk under the
     *  app's key (the drawer starts such apps through [PrivateSpaceRepository.launch], which counts nothing).
     *
     *  The launch is ANNOUNCED before the start, at the moment it is asked for
     *  ([AppUsageRepository.launchAsked]): Android's own report of it (read later, while apps opened elsewhere
     *  are counted) can only come after that moment, and from the announcement on a read of Android's record
     *  knows of the launch, though its own note is written by a coroutine that may come after the read. That
     *  is how the two are known for one launch in either order ([AppUsageRepository.recordOpenings]). Android
     *  reports only the apps of the user the launcher runs as: a work profile's app is scored, and waits for
     *  no report. Its note can be written after the switch was turned, and it waits for a report only in the
     *  count it was asked in: the store tells that by the moment of the announcement, as the note is written
     *  (nothing is read here, on the caller's thread, where a read of the store cannot be waited for). */
    fun launch(appItem: AppItem, sourceBounds: Rect? = null, options: Bundle? = null): Result<Unit> {
        // Nothing of a private app, not even for the moment of its start.
        val asked = if (privateSpace.isPrivate(appItem.userSerial)) {
            null
        } else {
            appUsageRepository.launchAsked(appItem.key, androidReports = appItem.user == Process.myUserHandle())
        }
        val result = source.launch(appItem, sourceBounds, options)
        if (asked != null) {
            if (result.isSuccess) scope.launch { appUsageRepository.recordLaunch(asked) } else appUsageRepository.launchNotMade(asked)
        }
        return result
    }
}
