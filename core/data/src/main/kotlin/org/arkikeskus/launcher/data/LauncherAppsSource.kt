package org.arkikeskus.launcher.data

import android.content.ComponentCallbacks
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.LauncherUserInfo
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.annotation.RequiresApi
import coil3.ImageLoader
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.IconEpochs
import org.arkikeskus.launcher.model.IconShape
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/** Pure decision behind [LauncherAppsSource.isAppInstalled]; [profile] is the profile lookup's outcome. */
internal fun <U : Any> installVerdict(profile: Result<U?>, appInfo: (U) -> Result<*>): Boolean {
    // A lookup that THREW is not a removed profile: only a successful null answer is definitive.
    if (profile.isFailure) return true
    val user = profile.getOrNull() ?: return false // the whole profile is gone → its rows are stale
    val result = appInfo(user)
    return result.isSuccess || result.exceptionOrNull() !is PackageManager.NameNotFoundException
}

/**
 * Wraps [LauncherApps]: streams the installed launchable apps (reacting to install/remove/change),
 * launches apps, and resolves their icons.
 */
@Singleton
class LauncherAppsSource @Inject constructor(
    @ApplicationContext private val context: Context,
    private val iconPacks: IconPackRepository,
    // Provider breaks the instantiation cycle: the ImageLoader itself is built with this source.
    private val imageLoader: Provider<ImageLoader>,
    private val labelCache: AppLabelCache,
    private val profiles: ProfileSystem,
) : AppRowResolver {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)

    private val _privateIconEpochs = MutableStateFlow(IconEpochs())

    /**
     * Re-fetch tokens for the private apps' icons, apart from [iconEpochs]: a private app that was updated moves
     * its own token here, so its icon on the Private tab is asked for again, and nothing shared hears of it.
     */
    val privateIconEpochs: StateFlow<IconEpochs> = _privateIconEpochs

    private val _userConfigChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * One signal each time Android says a profile's own configuration changed (Android 16 and later,
     * `LauncherApps.Callback.onUserConfigChanged`): the private space's "hide when locked" among it, which has
     * no broadcast. No package event and no rescan follow from it.
     */
    val userConfigChanges: Flow<Unit> = _userConfigChanges

    private val _privateApps = MutableStateFlow<List<AppItem>>(emptyList())

    /**
     * The unlocked private space's apps, A to Z; empty while the space is locked or the device has none. Kept in
     * memory only and apart from [appsFlow]: nothing that reads the shared list, and nothing that is written
     * to the disk (the label cache), ever holds a private app. Refreshed by every scan of [appsFlow].
     */
    val privateApps: StateFlow<List<AppItem>> = _privateApps

    /** Package names from LauncherApps callbacks, in batches for ONE collector ([EventPool]) — lets
     *  feature-layer caches (e.g. resolved pinned shortcuts) invalidate per package instead of
     *  guessing from full app-list reloads. */
    private val packageEventPool = EventPool<String>()
    val packageEvents: Flow<Set<String>> = packageEventPool.batches

    /** (package, profile serial) from onPackageRemoved — a DEFINITIVE uninstall for that profile —
     *  in batches for ONE collector ([EventPool]): an uninstall during a burst, or while no
     *  ViewModel is there to collect, must still reach the home-row cleanup. Updates fire
     *  onPackageChanged and storage ejection onPackagesUnavailable, so neither can reach this flow
     *  and trigger a wrongful cleanup. */
    private val packageRemovalPool = EventPool<Pair<String, Long>>()
    val packageRemovals: Flow<Set<Pair<String, Long>>> = packageRemovalPool.batches

    /**
     * (package, profile serial) whose app shortcuts were added, updated, disabled or removed, in
     * batches for ONE collector ([EventPool]). The home collector waits for [ShortcutPinLock]
     * through a whole restore, and a chat app re-publishes on every message: the pool keeps every
     * owner of that time without a backlog.
     */
    private val shortcutChangePool = EventPool<Pair<String, Long>>()
    val shortcutChanges: Flow<Set<Pair<String, Long>>> = shortcutChangePool.batches

    /** Re-fetch tokens for app icons (see [IconEpochs]): a package update bumps that package, an
     *  icon-pack content change bumps the global generation. AppIcon feeds these into the Coil
     *  model/cache key, so even icons already on screen re-fetch immediately. */
    private val _iconEpochs = iconPacks.iconEpochs
    val iconEpochs: StateFlow<IconEpochs> = _iconEpochs

    /** Fail-safe install check for the ghost-row sweep: only a definitive "name not found" (or a
     *  removed profile) answers false — any other failure keeps the row (a locked work profile or
     *  a transient Binder error must never wipe real items). */
    fun isAppInstalled(packageName: String, userSerial: Long): Boolean {
        val um = userManager ?: return true
        return installVerdict(runCatching { um.getUserForSerialNumber(userSerial) }) { user ->
            runCatching { launcherApps.getApplicationInfo(packageName, 0, user) }
        }
    }

    /** The profile behind [userSerial] when its apps can be queried right now: not paused (quiet
     *  mode, a locked private space) and unlocked. Null when it's gone, unavailable or unknown. */
    private fun availableProfile(userSerial: Long): UserHandle? {
        val um = userManager ?: return null
        val user = um.getUserForSerialNumber(userSerial) ?: return null
        return if (um.isQuietModeEnabled(user) || !um.isUserUnlocked(user)) null else user
    }

    override fun launchTargets(packageName: String, userSerial: Long): PackageTargets {
        return try {
            val user = availableProfile(userSerial) ?: return PackageTargets.Unknown
            // False for a disabled package as well as a missing one: disabled apps are kept on purpose.
            if (!launcherApps.isPackageEnabled(packageName, user)) return PackageTargets.Unknown
            PackageTargets.Launchable(
                launcherApps.getActivityList(packageName, user).map { it.componentName.className }.distinct(),
            )
        } catch (e: Exception) {
            PackageTargets.Unknown
        }
    }

    override val shortcutCopies = ShortcutCopies(context)

    internal fun shortcutPermission(): Boolean? = try {
        launcherApps.hasShortcutHostPermission()
    } catch (_: Exception) {
        null
    }

    // The own serial is stable for the life of this process. Do not cache a failed read.
    @Volatile private var homeSerial: Long? = null

    private fun shortcutProfiles(serial: Long): List<ProfileSnapshot>? {
        val own = homeSerial ?: ownUserSerial()?.also { homeSerial = it }
        if (serial == own) return listOf(ProfileSnapshot(serial, ProfileKind.Own, badged = false, paused = false))
        // Even a device without work profiles lists its own user. Empty means the read failed.
        return try {
            profiles.snapshot().ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    private fun generalProfile(serial: Long, snapshot: List<ProfileSnapshot>? = shortcutProfiles(serial)): ProfileSnapshot? {
        val profile = snapshot?.firstOrNull { it.serial == serial } ?: return null
        if (profile.kind == ProfileKind.Own) return profile
        val listing = listingOf(false, serial, mapOf(serial to profile.kind), Build.VERSION.SDK_INT)
        return profile.takeIf { listing == Listing.General }
    }

    override fun mayKeepShortcut(serial: Long): Boolean? =
        shortcutProfiles(serial)?.let { generalProfile(serial, it) != null }

    /** Omit confirmed losses. An id with a null value is visible without a live answer.
     * During a work pause use the very app list that supplies the home screen. */
    internal fun homeShortcuts(pkg: String, serial: Long, ids: Collection<String>, apps: List<AppItem>): Map<String, ShortcutInfo?> {
        val profile = generalProfile(serial) ?: return emptyMap()
        if (profile.kind != ProfileKind.Own) {
            val paused = profile.paused || runCatching { availableProfile(serial) }.getOrNull() == null
            if (paused && apps.none { it.userSerial == serial && it.packageName == pkg }) return emptyMap()
        }
        return shortcuts(pkg, profile, ids) ?: ids.associateWith { null }
    }

    /** A null map is an unanswered query. An absent key in a non-null map is a confirmed loss.
     * Recheck access after an omission: a profile going quiet can produce an empty answer. */
    private fun shortcuts(packageName: String, profile: ProfileSnapshot, ids: Collection<String>): Map<String, ShortcutInfo>? {
        if (profile.paused) return null
        val serial = profile.serial
        fun allowed(): UserHandle? {
            val user = availableProfile(serial) ?: return null
            return user.takeIf { launcherApps.hasShortcutHostPermission() && launcherApps.isPackageEnabled(packageName, it) }
        }
        return try {
            val user = allowed() ?: return null
            val query = LauncherApps.ShortcutQuery()
                .setPackage(packageName)
                .setShortcutIds(ids.toList())
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST,
                )
            val found = launcherApps.getShortcuts(query, user)?.associateBy { it.id } ?: return null
            if (ids.any { it !in found } && (allowed() != user || generalProfile(serial)?.paused != false)) null else found
        } catch (_: Exception) {
            null
        }
    }

    override fun missingShortcuts(packageName: String, userSerial: Long, shortcutIds: Collection<String>): Set<String> {
        if (shortcutIds.isEmpty()) return emptySet()
        val profile = generalProfile(userSerial) ?: return emptySet()
        val found = shortcuts(packageName, profile, shortcutIds) ?: return emptySet()
        return shortcutIds.toSet() - found.keys
    }

    override fun isPinnedHere(packageName: String, userSerial: Long, shortcutId: String): Boolean? = try {
        val user = availableProfile(userSerial)
        if (user == null || !launcherApps.hasShortcutHostPermission()) {
            null
        } else {
            // FLAG_MATCH_PINNED alone: the shortcuts pinned by this launcher, not by any other.
            val query = LauncherApps.ShortcutQuery()
                .setPackage(packageName)
                .setShortcutIds(listOf(shortcutId))
                .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            launcherApps.getShortcuts(query, user)?.any { it.id == shortcutId && it.isPinned }
        }
    } catch (e: Exception) {
        null
    }

    override fun isTemporarilyUnavailable(packageName: String, userSerial: Long): Boolean {
        val um = userManager ?: return true
        return try {
            val user = um.getUserForSerialNumber(userSerial) ?: return false // the profile was removed for good
            if (um.isQuietModeEnabled(user) || !um.isUserUnlocked(user)) return true
            // Archived (Android 15+): the app is "not installed" to the package manager, but the
            // launcher still lists it, LauncherApps reports it enabled, and a tap restores it — its
            // home icon and folder place must survive, as they do in Launcher3. Only an archived
            // package is enabled while NOT installed; an installed app is enabled too, and the
            // page purge asks here without an install check first, so both halves are checked.
            if (Build.VERSION.SDK_INT >= 35 && !isInstalledNow(packageName, user) &&
                launcherApps.isPackageEnabled(packageName, user)
            ) return true
            // Unmounted storage: the package manager still knows the app (with uninstalled packages
            // included) but can't launch it — Launcher3's "app on SD card" check.
            val info = launcherApps.getApplicationInfo(packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES, user)
            (info.flags and ApplicationInfo.FLAG_EXTERNAL_STORAGE) != 0 && !launcherApps.isPackageEnabled(packageName, user)
        } catch (e: PackageManager.NameNotFoundException) {
            false
        } catch (e: Exception) {
            true
        }
    }

    /** Whether the package manager returns [packageName] as installed for [user] right now. */
    private fun isInstalledNow(packageName: String, user: UserHandle): Boolean = try {
        launcherApps.getApplicationInfo(packageName, 0, user)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    override fun ownUserSerial(): Long? =
        runCatching { userManager?.getSerialNumberForUser(Process.myUserHandle()) }.getOrNull()?.takeIf { it >= 0 }

    override fun pinShortcuts(packageName: String, userSerial: Long, shortcutIds: List<String>): Boolean = try {
        val user = availableProfile(userSerial)
        if (user == null || !launcherApps.hasShortcutHostPermission()) {
            false
        } else {
            launcherApps.pinShortcuts(packageName, shortcutIds, user)
            true
        }
    } catch (e: Exception) {
        false
    }

    /**
     * Streams the launchable apps of every profile. [reloadSignals] re-runs the query from outside
     * the `LauncherApps.Callback`: the profile broadcasts, since the callback never reports a profile
     * coming, going or pausing. Each signal is one reload request (conflated with the rest).
     */
    fun appsFlow(reloadSignals: Flow<Unit> = emptyFlow()): Flow<List<AppItem>> = callbackFlow {
        val handler = Handler(Looper.getMainLooper())

        // One serial worker fed by a conflated trigger, NOT a coroutine per event: overlapping
        // scans could complete out of order, leaving the flow's latest value a stale snapshot after
        // a burst of package events (install storms, batch updates). Serializing guarantees the
        // newest scan is emitted last; conflation coalesces the burst into one rescan.
        val reloads = Channel<Unit>(Channel.CONFLATED)
        fun reload() {
            dateReader.value?.invalidate()
            reloads.trySend(Unit)
        }
        launch(Dispatchers.IO) {
            for (unused in reloads) {
                val reader = dateReader.value
                val generation = reader?.listing?.value
                scanApps(send = { trySend(it) }) { scanned ->
                    if (reader != null && generation != null && reader === dateReader.value) {
                        reader.listed(generation, scanned)
                    }
                }
            }
        }
        launch { reloadSignals.collect { reload() } }
        launch { dateReader.collect { if (it != null) reload() } }

        fun packageEvent(vararg packageNames: String, iconsMayHaveChanged: Boolean = false) {
            packageNames.forEach { packageEventPool.add(it) }
            // The rescan below reads this package's labels again (an update may have renamed it).
            packageNames.forEach(labelCache::invalidatePackage)
            // An updated/replaced package bumps its icon epoch: the epoch is in the Coil model/cache
            // key, so the changed app's icon re-fetches everywhere — including AsyncImages already on
            // screen (dock, open home page, drawer top), which only re-launch when the model changes.
            // A memory-cache clear alone left those painters showing the OLD icon until process death.
            if (iconsMayHaveChanged) {
                _iconEpochs.update { it.bump(packageNames.asIterable()) }
            }
            // A changed icon PACK invalidates every mapped/masked icon, not just its own package:
            // bump the global generation (re-keys all icons) and drop the now-dead cache entries.
            if (iconPacks.invalidateAll(packageNames)) {
                _iconEpochs.update { it.bumpGlobal() }
                runCatching { imageLoader.get().memoryCache?.clear() }
            }
            reload()
        }

        // Whose event it is decides what may learn of it, exactly as [listingOf] decides where the profile's
        // apps are listed. Everything [packageEvent] feeds is keyed by package alone, and a private app can be
        // the twin of a personal one: heard as a package event, its removal would clear the twin's home rows
        // and its update would drop the twin's label from the cache that is written to the disk. The own user
        // and every profile below Android 15 are answered without asking the system anything.
        fun listing(user: UserHandle): Listing {
            if (user == Process.myUserHandle() || Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                return Listing.General
            }
            val serial = runCatching { userManager?.getSerialNumberForUser(user) }.getOrNull()?.takeIf { it >= 0 }
            return listingOf(false, serial, profiles.snapshot().associate { it.serial to it.kind }, Build.VERSION.SDK_INT)
        }

        /** A package event of [user]: [shared] for a profile of the shared list; for the private space only
         *  the rescan that reads its own list again, after its own icon tokens moved for [privateIcons] (the
         *  packages whose icons may be others now); nothing for a profile of unknown kind. */
        fun route(user: UserHandle, privateIcons: List<String> = emptyList(), shared: () -> Unit) = when (listing(user)) {
            Listing.General -> shared()
            Listing.Private -> {
                if (privateIcons.isNotEmpty()) privateIconsChanged(privateIcons)
                reload()
            }
            Listing.Nowhere -> Unit
        }

        val callback = object : LauncherApps.Callback() {
            override fun onPackageAdded(packageName: String, user: UserHandle) = route(user) { packageEvent(packageName) }
            override fun onPackageRemoved(packageName: String, user: UserHandle) = route(user) {
                val serial = runCatching { userManager?.getSerialNumberForUser(user) }.getOrNull() ?: 0L
                packageRemovalPool.add(packageName to serial)
                packageEvent(packageName)
            }
            override fun onPackageChanged(packageName: String, user: UserHandle) =
                route(user, privateIcons = listOf(packageName)) { packageEvent(packageName, iconsMayHaveChanged = true) }
            override fun onPackagesAvailable(names: Array<out String>, user: UserHandle, replacing: Boolean) =
                route(user, privateIcons = if (replacing) names.toList() else emptyList()) {
                    packageEvent(*names, iconsMayHaveChanged = replacing)
                }

            // Android 16 and later; never called below (the method is simply one more of this class there).
            override fun onUserConfigChanged(launcherUserInfo: LauncherUserInfo) {
                _userConfigChanges.tryEmit(Unit)
            }
            override fun onPackagesUnavailable(names: Array<out String>, user: UserHandle, replacing: Boolean) =
                route(user) { packageEvent(*names) }

            // Only the default home app receives it. Not a package event: chat apps re-publish their
            // shortcuts on every message, and those must not rescan the app list. So a private app's
            // change is not heard at all: no shortcut of the private space is kept anywhere.
            override fun onShortcutsChanged(packageName: String, shortcuts: MutableList<ShortcutInfo>, user: UserHandle) {
                if (listing(user) != Listing.General) return
                val serial = runCatching { userManager?.getSerialNumberForUser(user) }.getOrNull() ?: 0L
                shortcutChangePool.add(packageName to serial)
            }
        }

        // Labels are resolved in the process locale at query time. A system-language change — or
        // an Android 13+ per-app language switch, which recreates the activity but not this
        // singleton — would otherwise leave the drawer, the home grid and the search index on the
        // old language until the next package event. The application-level callback fires after
        // the process Resources carry the new locales, so the rescan reads the new labels.
        var locales = context.resources.configuration.locales.toLanguageTags()
        val localeCallback = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                val now = newConfig.locales.toLanguageTags()
                if (now != locales) {
                    locales = now
                    reload()
                }
            }
            override fun onLowMemory() = Unit
        }
        context.registerComponentCallbacks(localeCallback)

        launcherApps.registerCallback(callback, handler)
        reload()
        awaitClose {
            launcherApps.unregisterCallback(callback)
            context.unregisterComponentCallbacks(localeCallback)
        }
    }

    // The repository shares one date reader for the active profile. End its cache with that
    // subscription. Prune on the scanning thread even when an old package call is still blocked.
    private class ListingSnapshot(val activities: List<Scanned>? = null)
    private class DateReader {
        val listing = MutableStateFlow(ListingSnapshot())
        val dates = MutableStateFlow<Map<String, Long>?>(null)

        @Synchronized fun invalidate() { listing.value = ListingSnapshot() }

        @Synchronized fun listed(started: ListingSnapshot, apps: List<Scanned>) {
            val keys = apps.mapTo(HashSet()) { it.packageKey }
            dates.value = dates.value?.filterKeys { it in keys }
            // Even a scan overtaken during label lookup is displayed, so its removals
            // must take effect. Only the current scan can start a new reading.
            if (listing.value === started) listing.value = ListingSnapshot(apps)
        }

        suspend fun read() {
            listing.collectLatest { snapshot ->
                val activities = snapshot.activities ?: return@collectLatest
                val result = mutableMapOf<String, Long>()
                for (activity in activities) {
                    currentCoroutineContext().ensureActive()
                    if (listing.value !== snapshot) return@collectLatest
                    result.getOrPut(activity.packageKey) {
                        runCatching { activity.info.firstInstallTime }.getOrDefault(0L)
                    }
                }
                synchronized(this) {
                    if (listing.value === snapshot) dates.value = result
                }
            }
        }
    }

    private val dateReader = MutableStateFlow<DateReader?>(null)
    internal val retainsInstallListing get() = dateReader.value?.listing?.value?.activities != null

    internal val installTimes: Flow<Map<String, Long>?> = channelFlow {
        val reader = DateReader()
        dateReader.value = reader
        try {
            launch(Dispatchers.IO) { reader.read() }
            reader.dates.collect { send(it) }
        } finally {
            dateReader.compareAndSet(reader, null)
        }
    }

    /** A launcher activity of one profile, as a scan listed it. */
    private class Scanned(val info: LauncherActivityInfo, val user: UserHandle, val serial: Long) {
        val packageName: String = info.componentName.packageName
        val packageKey = "$packageName/$serial"
        val key = "$packageName/${info.componentName.className}/$serial"
    }

    /**
     * One scan of every profile's launchable apps. The private space's go to [privateApps] and are left out of
     * everything below; a profile of unknown kind is not listed at all on Android 15 and later ([listingOf]).
     * The rest is the shared list, [send]ed once with the labels the
     * [labelCache] hands out — the persisted ones at once, the rest read now — and, when the cache
     * still has persisted labels to check (the first scan of a process), once more if any of them
     * turned out to have changed. See [AppLabelCache] for why: reading a label opens the package's
     * resources, and the home rows wait for this list.
     */
    private suspend fun scanApps(send: (List<AppItem>) -> Unit, listed: (List<Scanned>) -> Unit) {
        labelCache.prepare(context.resources.configuration.locales.toLanguageTags())
        // BEFORE the listing: the activities listed are snapshots, so a package event after this point
        // makes any label read from them suspect (AppLabelCache.Reading).
        val generations = labelCache.generations()
        val own = Process.myUserHandle()
        // ONE snapshot for the whole scan: where each profile's apps go ([listingOf]), and whether the private
        // space is unlocked. Decided before a profile's apps are asked for, so nothing of a profile that is not
        // listed is ever read.
        val snapshot = profiles.snapshot()
        val kinds = snapshot.associate { it.serial to it.kind }
        fun list(user: UserHandle, serial: Long): List<Scanned> =
            runCatching { launcherApps.getActivityList(null, user) }.getOrElse { emptyList() }.map { Scanned(it, user, serial) }
        val scanned = ArrayList<Scanned>()
        val private = ArrayList<Scanned>()
        for (user in runCatching { userManager?.userProfiles }.getOrNull() ?: listOf(own)) {
            val reported = runCatching { userManager?.getSerialNumberForUser(user) }.getOrNull()
            val serial = reported?.takeIf { it >= 0 }
            when (listingOf(user == own, serial, kinds, Build.VERSION.SDK_INT)) {
                Listing.General -> scanned += list(user, reported ?: 0L)
                // A locked space lists nothing: its apps are not even asked for.
                Listing.Private -> if (serial != null && snapshot.any { it.serial == serial && !it.paused }) {
                    private += list(user, serial)
                }
                Listing.Nowhere -> Unit
            }
        }
        // Read fresh on every scan and never through the label cache, which is written to the disk.
        val listedPrivate = private.map { s ->
            AppItem(
                packageName = s.packageName,
                className = s.info.componentName.className,
                user = s.user,
                userSerial = s.serial,
                label = readLabel(s.info),
            )
        }.sortedBy { it.label.lowercase() }
        val before = _privateApps.value
        _privateApps.value = listedPrivate
        // An icon outlives its app's place on the list nowhere: not even in the image loader's memory.
        val listedKeys = listedPrivate.mapTo(HashSet()) { it.key }
        forgetIcons(before.filterNot { it.key in listedKeys })
        fun toItems(labelOf: (Scanned) -> String) = scanned.map { s ->
            AppItem(
                packageName = s.info.componentName.packageName,
                className = s.info.componentName.className,
                user = s.user,
                userSerial = s.serial,
                label = labelOf(s),
            )
        }.sortedBy { it.label.lowercase() }
        // A reading carries its package's generation from the snapshot above: a package event since
        // drops it (AppLabelCache.Reading), and the rescan the event queues reads the label again.
        fun read(s: Scanned) = AppLabelCache.Reading(readLabel(s.info), generations[s.packageName] ?: 0)
        val shown = HashMap<String, String>()
        listed(scanned)
        send(toItems { s ->
            val label = labelCache.label(s.key) ?: read(s).also { labelCache.put(s.key, it.label, it.generation) }.label
            shown[s.key] = label
            label
        })

        labelCache.retain(scanned.mapTo(HashSet()) { it.key })
        val unverified = labelCache.unverified()
        if (unverified.isNotEmpty()) {
            val fresh = scanned.filter { it.key in unverified }.associate { it.key to read(it) }
            // A key an event overtook meanwhile has no label in the cache any more: this emission keeps
            // what it showed, the queued rescan brings the new one.
            if (labelCache.verify(fresh)) send(toItems { s -> labelCache.label(s.key) ?: shown[s.key].orEmpty() })
        }
        labelCache.persist()
    }

    /**
     * The icons of the private packages [packageNames] may be others now (the app was updated or replaced).
     * Their own tokens move on, so an icon on the Private tab or among a search's results is asked for again
     * under a new key, and what the image loader's memory holds under the old keys goes. The shared tokens
     * ([iconEpochs]) are keyed by package alone and stay as they are: the personal twin of such a package did
     * not change, and nothing shared is to hear of a private package's event.
     */
    private fun privateIconsChanged(packageNames: List<String>) {
        _privateIconEpochs.update { it.bump(packageNames) }
        forgetIcons(_privateApps.value.filter { it.packageName in packageNames })
    }

    /**
     * Drops what the image loader's memory holds for [apps], in every look their icons were asked in. Used
     * for the private apps that left their list (the space locked, an app was removed): their icons are
     * never on the disk (an icon request's result is memory only), so this is all there is of them.
     */
    private fun forgetIcons(apps: List<AppItem>) {
        if (apps.isEmpty()) return
        runCatching {
            val memory = imageLoader.get().memoryCache ?: return
            val prefixes = apps.map { appIconKeyPrefix(it.key) }
            memory.keys.filter { key -> prefixes.any { key.key.startsWith(it) } }.forEach { memory.remove(it) }
        }
    }

    /** The app's own label, read from its resources (the costly call this cache exists for). */
    private fun readLabel(info: LauncherActivityInfo): String = info.label?.toString().orEmpty()

    /**
     * Launches [appItem], opening from [sourceBounds] (the icon on screen) with [options] (its zoom)
     * when given. A launcher is the device's HOME, so a single failed launch (app removed mid-tap,
     * profile locked, activity no longer launchable) must never crash the process — the error is
     * captured in the [Result] for the caller to log or surface.
     */
    fun launch(appItem: AppItem, sourceBounds: Rect? = null, options: Bundle? = null): Result<Unit> = runCatching {
        launcherApps.startMainActivity(appItem.componentName, appItem.user, sourceBounds, options)
    }

    /**
     * The launcher entry the system lists first for [packageName] in [user] — the one the package's
     * launch intent resolves to when it declares several MAIN/LAUNCHER activities. Resolved through
     * [LauncherApps] so work-profile packages resolve in their own profile. Null when the package has
     * no launcher entry or the profile is unavailable.
     */
    fun launchClassName(packageName: String, user: UserHandle): String? = runCatching {
        launcherApps.getActivityList(packageName, user).firstOrNull()?.componentName?.className
    }.getOrNull()

    internal fun defaultAppIcon(): Drawable = context.packageManager.defaultActivityIcon

    private fun iconActivity(app: AppItem): LauncherActivityInfo? =
        launcherApps.getActivityList(app.packageName, app.user)
            .firstOrNull { it.componentName.className == app.className }

    internal fun loadPackIcon(app: AppItem, iconPack: String): Drawable? {
        val pack = iconPacks.get(iconPack) ?: return null
        if (pack.drawableName(app.componentName) == null || iconActivity(app) == null) return null
        return pack.getIcon(app.componentName)
    }

    /** The app's icon in its own profile, with the configured shape and optional theme. */
    internal fun loadOwnIcon(
        app: AppItem,
        themed: Boolean,
        dark: Boolean,
        themeAll: Boolean,
        shape: IconShape,
    ): Drawable? {
        val info = iconActivity(app) ?: return null
        if (themed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            themedIcon(info, dark)?.let { return ownIconInShape(it, shape, context.resources) }
            if (themeAll) silhouetteThemedIcon(info, dark)?.let { return ownIconInShape(it, shape, context.resources) }
        }
        if (shape == IconShape.SYSTEM) return info.getBadgedIcon(0)
        // Apply the profile badge after cutting the icon to the user's shape.
        val own = info.getIcon(0) ?: return null
        return context.packageManager.getUserBadgedIcon(ownIconInShape(own, shape, context.resources), app.user)
    }

    /**
     * Builds a Material You themed icon from [info]'s monochrome layer, or null if it has none (most
     * non-Google apps). The monochrome drawable is the adaptive-icon foreground glyph; we tint it and
     * composite it over a solid Monet-coloured background as a fresh AdaptiveIconDrawable, so the
     * platform applies the icon mask and foreground scaling for us.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun themedIcon(info: LauncherActivityInfo, dark: Boolean): Drawable? {
        val adaptive = info.getIcon(0) as? AdaptiveIconDrawable ?: return null
        val mono = (adaptive.monochrome ?: return null).mutate()
        val (bg, fg) = themedColors(dark)
        mono.setTint(fg)
        return AdaptiveIconDrawable(ColorDrawable(bg), mono)
    }

    /**
     * A themed icon for an app without a monochrome layer (a Telegram request, "Theme every icon"):
     * the adaptive foreground, or the whole legacy icon inset, as a one-colour silhouette over the
     * Monet background, so it sits among the real themed icons instead of breaking the set.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun silhouetteThemedIcon(info: LauncherActivityInfo, dark: Boolean): Drawable? {
        val icon = info.getIcon(0) ?: return null
        val adaptive = icon as? AdaptiveIconDrawable
        val glyph = adaptive?.foreground ?: icon
        val (bg, fg) = themedColors(dark)
        val silhouette = silhouetteDrawable(glyph, fg, adaptive = adaptive != null, resources = context.resources)
        return AdaptiveIconDrawable(ColorDrawable(bg), silhouette)
    }

    /** Background/foreground colours for themed icons, from the system dynamic (Monet) palette. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun themedColors(dark: Boolean): Pair<Int, Int> = if (dark) {
        context.getColor(android.R.color.system_neutral1_800) to
            context.getColor(android.R.color.system_accent1_100)
    } else {
        context.getColor(android.R.color.system_accent1_100) to
            context.getColor(android.R.color.system_neutral2_700)
    }
}
