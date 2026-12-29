package org.arkikeskus.launcher.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.arkikeskus.launcher.data.ActiveNotification
import org.arkikeskus.launcher.data.BatchDelivery
import org.arkikeskus.launcher.data.BatchSchedule
import org.arkikeskus.launcher.data.MessageHeuristics
import org.arkikeskus.launcher.data.NotificationBadgeRepository
import org.arkikeskus.launcher.data.PeopleGrouping
import org.arkikeskus.launcher.data.PersonEntry
import org.arkikeskus.launcher.data.PersonEventKind
import org.arkikeskus.launcher.data.ReplyAction
import org.arkikeskus.launcher.data.PrivateSpaceRepository
import org.arkikeskus.launcher.data.SettingsRepository
import org.arkikeskus.launcher.data.StatusNotification
import javax.inject.Inject

/**
 * Streams notification-dot counts into [NotificationBadgeRepository]. On every connect/post/remove we
 * recompute the full snapshot from [getActiveNotifications] (simple and always consistent) and group
 * the notifications by package + profile.
 *
 * Two filters, deliberately different (this is why the status-bar icons show more than the dots):
 * - **Dots** use the strict "badge-worthy" filter, mirroring AOSP Launcher3's
 *   `NotificationListener.notificationIsValidForUI`: the channel must allow badges, group summaries and
 *   content-less notifications are skipped, and ongoing notifications on the legacy default channel
 *   don't count. This keeps the home-icon dots meaningful.
 * - **Status-bar icons** use a looser "icon-worthy" filter (not a group summary + has a title or text),
 *   like the real system status bar — so low-priority/silent notifications whose channel sets
 *   `canShowBadge = false` (e.g. Google News) still show their glyph in the bar.
 * - **People tiles** take only conversation-like notifications (messages, calls, mail — see
 *   [personEntry]) and reduce each to its sender, newest text and quick actions; the repository
 *   groups them by person across apps.
 * - **Batch delivery** (opt-in) keeps the launcher's dots and status icons quiet until delivery;
 *   people tiles show "waiting". Android notifications stay active, so updates to the same key
 *   still arrive here and can bypass the batch for pinned people, missed calls and one-time codes.
 *
 * Requires the user to grant notification access (Settings → Notifications → Device & app
 * notifications); until then the system never binds this service.
 */
@AndroidEntryPoint
class NotificationDotListenerService : NotificationListenerService() {

    @Inject
    lateinit var badgeRepository: NotificationBadgeRepository

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Inject
    lateinit var privateSpace: PrivateSpaceRepository

    /** Lives while the listener is connected; carries the batch settings + pins into [holdForBatch]. */
    private var settingsJob: Job? = null

    /** Lives while the listener is connected; reads the notifications again when a profile's kind becomes known. */
    private var profilesJob: Job? = null

    /**
     * The keys of the notifications left alone at their post ([isPrivate]): the private space's, and those of a
     * profile that could not be placed yet. Memory only. A key leaves when its notification is removed, when it
     * is posted again and that post can decide it (read, with the stored settings known), when it is decided
     * ([decideThoseLeftAlone]) and when the listener disconnects; never because a fetch of the active
     * notifications came back without it (a fetch can fail, or come back empty), and never before its batch
     * decision can be made. While a key is here its notification is not shown. Touched only from the main thread.
     */
    private val leftAlone = HashSet<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile private var batchEnabled = false
    @Volatile private var batchTimes: List<Int> = emptyList()
    /** Person keys that always come through: pinned people and the aliases that merge into them. */
    @Volatile private var vipKeys: Set<String> = emptySet()

    /** Packages that handle mailto: links — the mail clients. Their notifications carry the sender
     *  as the title and the subject as the text, but almost none set CATEGORY_EMAIL (Gmail doesn't),
     *  so the app being a mail client is the signal. Re-read on connect and package changes. */
    @Volatile private var mailPackages: Set<String> = emptySet()

    /** Local delivery deadlines, including legacy snoozes made by earlier beta versions. */
    private val heldUntil = HashMap<String, Long>()
    private var heldLoaded = false
    private var settingsReady = false

    // Enter the FIFO queue at the snapshot, and hold the turn through a profile read retry.
    // The settings store releases its own write lock while waiting for the profile.
    private val heldWrites = Mutex()

    private fun persistHeld() {
        val snapshot = HashMap(heldUntil)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            heldWrites.withLock { runCatching { settingsRepository.setHeldNotifications(snapshot) } }
        }
    }

    private val userManager by lazy { getSystemService(UserManager::class.java) }

    /**
     * Whether [sbn] is a notification of the private space, or of a profile that may be one. Such a
     * notification is not read at all: it gets no dot, no status icon, no row in the notifications widget and
     * no people tile, and it is never held for batch delivery, whose keys are written to the settings. Which
     * profiles those are is [PrivateSpaceRepository.mustLeaveNoTrace]: from Android 15 every profile but the
     * own user and one the platform typed as a work or clone profile.
     */
    private fun isPrivate(sbn: StatusBarNotification): Boolean = privateSpace.mustLeaveNoTrace(sbn.user, userManager)

    /** Keys that have already fired a heads-up, so a FLAG_ONLY_ALERT_ONCE re-post doesn't re-trigger.
     *  Touched only from NLS callbacks (main thread), so it needs no synchronisation. */
    private val alertedKeys = HashSet<String>()

    private val handler = Handler(Looper.getMainLooper())
    private var snapshotRetriesLeft = 0
    private val retryRefresh = Runnable { refresh() }
    private val deliverBatch = Runnable { refreshWithRetries() }
    private var connected = false
    private var packageRefreshJob: Job? = null
    private var receiverRegistered = false
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            appLabels.clear()
            refreshMailPackages()
        }
    }
    private val timeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (heldUntil.isNotEmpty()) refreshWithRetries()
        }
    }

    private companion object {
        const val TAG = "NotifDots"
        const val MAX_SNAPSHOT_RETRIES = 2
        const val SNAPSHOT_RETRY_DELAY_MS = 500L

        /** Grace period for legacy snoozes to reappear before deleting stale bookkeeping. */
        const val RELEASE_SLACK_MS = 60_000L
    }

    /** Refresh now, allowing a bounded number of delayed retries if the snapshot read fails —
     *  without one, a single transient Binder failure would leave a removed notification visible
     *  until the next callback happens to fire. */
    private fun refreshWithRetries() {
        snapshotRetriesLeft = MAX_SNAPSHOT_RETRIES
        handler.removeCallbacks(retryRefresh)
        refresh()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.d(TAG, "listener connected")
        connected = true
        settingsReady = false
        badgeRepository.registerCanceller { key -> runCatching { cancelNotification(key) } }
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            ContextCompat.registerReceiver(this, packageReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            ContextCompat.registerReceiver(this, timeReceiver, IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_SCREEN_ON)
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        mailPackages = queryMailPackages()
        // A notification of a profile that could not be placed yet is left alone ([isPrivate]: it may be a
        // private space). A new work profile is such a profile until the launcher has read its kind, and its
        // first notifications arrive before that: once the kinds change, those that waited get what their post
        // skipped and everything active is read again ([profilesPlaced]).
        profilesJob?.cancel()
        profilesJob = scope.launch {
            privateSpace.classificationChanges.collect { profilesPlaced() }
        }
        settingsJob?.cancel()
        settingsJob = scope.launch {
            if (!heldLoaded) {
                val saved = runCatching { settingsRepository.heldNotifications.first() }.getOrDefault(emptyMap())
                for ((k, v) in saved) heldUntil.putIfAbsent(k, v)
                heldLoaded = true
            }
            combine(
                settingsRepository.settings, settingsRepository.pinnedPeople, settingsRepository.peopleAliases,
            ) { s, pinned, aliases ->
                val pins = pinned.map { it.key }.toSet()
                Triple(s.peopleBatchEnabled, BatchSchedule.parse(s.peopleBatchTimes), pins + aliases.filterValues { it in pins }.keys)
            }.distinctUntilChanged().onEach { (enabled, times, vips) ->
                batchEnabled = enabled
                batchTimes = times
                vipKeys = vips
                settingsReady = true
                refreshWithRetries()
            }.collect {}
        }
        refreshWithRetries()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
        handler.removeCallbacks(retryRefresh)
        handler.removeCallbacks(deliverBatch)
        stopPackageRefresh()
        settingsJob?.cancel()
        settingsJob = null
        profilesJob?.cancel()
        profilesJob = null
        leftAlone.clear()
        badgeRepository.clearCanceller()
        badgeRepository.setBadges(emptyMap())
        badgeRepository.setIcons(emptyList())
        badgeRepository.setActive(emptyList())
        badgeRepository.setPeople(emptyList())
        alertedKeys.clear()
        // Aggressive OEM battery managers (Samsung, Xiaomi, …) can unbind the listener; ask the system
        // to rebind so dots + status-bar icons come back on their own instead of the user having to
        // re-toggle notification access. No-op if the system declines.
        runCatching { requestRebind(ComponentName(this, NotificationDotListenerService::class.java)) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null && isPrivate(sbn)) {
            leftAlone += sbn.key
            return
        }
        // Posted again, and read this time. Android showed its heads-up, if it had one, at the post that was left
        // alone: the key counts as alerted, so an update that alerts only once is not taken for a first heads-up.
        if (sbn != null && sbn.key in leftAlone) {
            alertedKeys.add(sbn.key)
            // This post makes the batch decision below, which needs the stored settings. Until they are read the
            // key keeps waiting: [refresh] does not show the notification and decides it once they arrive.
            if (settingsReady) leftAlone.remove(sbn.key)
        }
        // A heads-up post makes the system transiently show ITS status bar over our content; tell the
        // repo so the home screen can blank the themed bar for that window (the reveal isn't dispatched
        // as an inset, so this is the only app-observable signal — see the audit note in StatusBar).
        if (sbn != null && isHeadsUpWorthy(sbn) && shouldAlert(sbn)) badgeRepository.notifyHeadsUp()
        if (sbn != null && settingsReady) holdForBatch(sbn)
        refreshWithRetries()
    }

    /** Keep the notification active in Android so every new message can be checked for exceptions. */
    private fun holdForBatch(sbn: StatusBarNotification) {
        val now = System.currentTimeMillis()
        val previous = heldUntil[sbn.key]
        val entry = runCatching { personEntry(sbn, 0L, currentRanking, Ranking()) }.getOrNull()
        val until = BatchDelivery.holdUntil(
            entry, previous, now, batchEnabled, vipKeys, BatchSchedule.nextDelivery(now, batchTimes),
        )
        if (until == null) heldUntil.remove(sbn.key) else heldUntil[sbn.key] = until
        if (until != previous) persistHeld()
    }

    /** What is known of the profiles' kinds has changed: everything active is read again ([refresh] gives the
     *  notifications that waited for it what their post skipped, see [decideThoseLeftAlone]). */
    private fun profilesPlaced() {
        if (connected) refreshWithRetries()
    }

    /**
     * A notification that was left alone at its post and whose profile is a shared one now (a work profile that
     * was new when its first message came) missed more than being shown: its post also enters it in the
     * alert-once bookkeeping and decides whether it waits for batch delivery. It gets both here, exactly as a
     * post gives them, and only it: a notification that was read at its post is not decided again (one that was
     * delivered would go back to waiting).
     *
     * Called by [refresh] with the notifications it has just fetched, before it shows anything of them. So the
     * decisions are made by whichever fetch succeeds: a fetch that failed, or came back empty although the
     * notification is there, decides nothing and loses nothing, and the retry does the work. Without the stored
     * settings the batch decision cannot be made: the keys wait, and [refresh] does not show their notifications
     * until a later refresh (the settings arriving make one) has decided them.
     */
    private fun decideThoseLeftAlone(active: Array<StatusBarNotification?>) {
        if (leftAlone.isEmpty() || !settingsReady) return
        for (sbn in active) {
            if (sbn == null || sbn.key !in leftAlone || isPrivate(sbn)) continue
            leftAlone.remove(sbn.key)
            // Android showed its heads-up, if it had one, when the notification came: the key counts as alerted,
            // so an update that alerts only once does not blank the themed status bar as a new heads-up would.
            alertedKeys.add(sbn.key)
            holdForBatch(sbn)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        if (sbn != null) leftAlone.remove(sbn.key)
        if (sbn != null && isPrivate(sbn)) {
            // Nothing of it is read. A key a version before 1.1.0 stored for it goes with it: once the
            // notification is gone, no refresh would find it to forget the key.
            if (heldUntil.remove(sbn.key) != null) persistHeld()
            return
        }
        if (sbn != null) alertedKeys.remove(sbn.key)
        // A user snoozing an already-held notification leaves its deadline intact. Only a real
        // removal (dismissed or cancelled by the app) forgets it.
        if (sbn != null && reason != REASON_SNOOZED && heldUntil.remove(sbn.key) != null) persistHeld()
        refreshWithRetries()
    }

    /** A FLAG_ONLY_ALERT_ONCE notification heads-ups only on its FIRST post; a re-post (same key) must
     *  not re-trigger (mirrors SystemUI's alertAgain / shouldHunAgain) — otherwise a frequently-updating
     *  ongoing HIGH-importance notification would keep the themed bar blanked forever. */
    private fun shouldAlert(sbn: StatusBarNotification): Boolean {
        val firstTime = alertedKeys.add(sbn.key)
        val onlyOnce = ((sbn.notification?.flags ?: 0) and Notification.FLAG_ONLY_ALERT_ONCE) != 0
        return firstTime || !onlyOnce
    }

    private fun refresh() {
        if (!connected || !heldLoaded) return
        val active = runCatching { activeNotifications }.getOrNull()
        if (active == null) {
            // A transient Binder failure: keep the last good snapshot (a stale removal self-heals on
            // the next post/remove callback) but leave a trail so a persistent failure is visible.
            Log.w(TAG, "activeNotifications unavailable; keeping the previous snapshot")
            if (snapshotRetriesLeft > 0) {
                snapshotRetriesLeft--
                handler.postDelayed(retryRefresh, SNAPSHOT_RETRY_DELAY_MS)
            }
            return
        }
        // Before anything is shown: the notifications that waited for their profile get what their post skipped.
        decideThoseLeftAlone(active)
        val ranking = runCatching { currentRanking }.getOrNull()
        val tmp = Ranking()
        val counts = HashMap<String, Int>()
        val iconCounts = HashMap<String, Int>()
        val visual = LinkedHashMap<String, StatusNotification>()
        val openable = HashMap<String, StatusNotification>()
        val people = ArrayList<PersonEntry>()
        val screensaver = ArrayList<ActiveNotification>()
        val now = System.currentTimeMillis()
        // Asked for only while something is held (the legacy snoozes of the migration below).
        val snoozed = if (heldUntil.isEmpty()) emptyList() else runCatching { snoozedNotifications }.getOrNull().orEmpty().filterNotNull()
        // A version before the private space was known held its messages like any other and wrote their keys
        // to the settings: such a key is forgotten here, at once, whatever its deadline, whether its
        // notification is active or snoozed.
        val privateKeys = if (heldUntil.isEmpty()) emptySet() else (active.filterNotNull() + snoozed).filter(::isPrivate).mapTo(HashSet()) { it.key }
        if (heldUntil.keys.removeAll(privateKeys)) persistHeld()
        val activeKeys = active.filterNotNull().map { it.key }.toSet()
        val released = heldUntil.filter { (key, until) ->
            settingsReady && key in activeKeys && (!batchEnabled || now >= until)
        }
        if (released.isNotEmpty()) {
            released.keys.forEach(heldUntil::remove)
            persistHeld()
        }
        for (sbn in active) {
            // Also not one that still waits for its decisions (left alone at its post, the settings not read yet).
            if (sbn == null || isPrivate(sbn) || sbn.key in leftAlone) continue
            val serial = runCatching { userManager?.getSerialNumberForUser(sbn.user) }.getOrNull() ?: 0L
            val key = "${sbn.packageName}/$serial"
            // People tiles: conversation-like notifications reduced to sender + text + actions; any
            // other real (icon-worthy, not ongoing) notification becomes an app-grouped entry.
            val person = runCatching { personEntry(sbn, serial, ranking, tmp) }.getOrNull()
            when {
                person != null -> people.add(person.copy(heldUntil = heldUntil[sbn.key] ?: 0L))
                isIconWorthy(sbn) && (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) == 0 ->
                    runCatching { appEntry(sbn, serial) }.getOrNull()?.let(people::add)
            }
            // Only launcher surfaces wait. Android's shade, sound and heads-up remain unchanged.
            if (sbn.key in heldUntil) continue
            // The screensaver's row gets the notification as it is; the screensaver itself tells an unread one
            // from the rest (not ongoing, not a group's summary, clearable). Added only here, past the three
            // checks above, so nothing of a private space, nothing undecided and nothing held reaches it.
            screensaver.add(
                ActiveNotification(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    postTime = sbn.postTime,
                    isOngoing = sbn.isOngoing,
                    isGroupSummary = ((sbn.notification?.flags ?: 0) and Notification.FLAG_GROUP_SUMMARY) != 0,
                    isClearable = sbn.isClearable,
                    smallIcon = sbn.notification?.smallIcon,
                ),
            )
            // Dots: strict badge-worthy filter (meaningful home-icon badges).
            if (isBadgeWorthy(sbn, ranking, tmp)) {
                counts[key] = (counts[key] ?: 0) + 1
            }
            // Status-bar icons + the notifications widget: looser filter so silent/low-priority
            // notifs (Google News etc.) show too. One entry per app — the most recent — carrying
            // the app's icon-worthy total so the widget's count always matches what it lists.
            if (isIconWorthy(sbn)) {
                val smallIcon = sbn.notification?.smallIcon ?: continue
                iconCounts[key] = (iconCounts[key] ?: 0) + 1
                val flags = sbn.notification?.flags ?: 0
                val entry = StatusNotification(
                    key = sbn.key,
                    packageName = sbn.packageName,
                    icon = smallIcon,
                    postTime = sbn.postTime,
                    userSerial = serial,
                    contentIntent = sbn.notification?.contentIntent,
                    autoCancel = (flags and Notification.FLAG_AUTO_CANCEL) != 0,
                    preferSmallIcon = sbn.notification?.extras
                        ?.getBoolean(Notification.EXTRA_PREFER_SMALL_ICON) == true,
                )
                val curVisual = visual[key]
                if (curVisual == null || sbn.postTime > curVisual.postTime) visual[key] = entry
                if (entry.contentIntent != null) {
                    val curOpen = openable[key]
                    if (curOpen == null || sbn.postTime > curOpen.postTime) openable[key] = entry
                }
            }
        }
        Log.d(TAG, "badge snapshot: ${counts.size} app(s) badged")
        badgeRepository.setBadges(counts)
        badgeRepository.setIcons(
            visual.map { (k, v) ->
                // Visual icon = newest notification; tap action = newest OPENABLE notification, so a
                // newer intentless post never buries an older tappable one. count = app's total.
                val open = openable[k]
                v.copy(
                    count = iconCounts[k] ?: 1,
                    key = open?.key ?: v.key,
                    contentIntent = open?.contentIntent,
                    autoCancel = open?.autoCancel ?: false,
                )
            }.sortedByDescending { it.postTime },
        )
        badgeRepository.setActive(screensaver)
        // Migration: earlier betas snoozed in Android. Those existing snoozes cannot be released
        // through the public listener API; keep showing them until Android delivers them.
        if (heldUntil.isNotEmpty()) {
            val snoozedKeys = snoozed.map { it.key }.toSet()
            for (sbn in snoozed) {
                if (sbn.key in activeKeys || isPrivate(sbn)) continue
                val until = heldUntil[sbn.key] ?: continue
                val serial = runCatching { userManager?.getSerialNumberForUser(sbn.user) }.getOrNull() ?: 0L
                val entry = runCatching { personEntry(sbn, serial, ranking, tmp) }.getOrNull() ?: continue
                people.add(entry.copy(heldUntil = until))
            }
            // Forget entries whose notification is gone for good (delivered and then dismissed, or
            // cancelled by its app while snoozed), so the persisted map doesn't grow forever.
            val stale = heldUntil.filter { (k, until) -> k !in activeKeys && k !in snoozedKeys && now > until + RELEASE_SLACK_MS }
            if (stale.isNotEmpty()) {
                stale.keys.forEach { heldUntil.remove(it) }
                persistHeld()
            }
        }
        badgeRepository.setPeople(PeopleGrouping.group(people))
        handler.removeCallbacks(deliverBatch)
        if (settingsReady) {
            heldUntil.filterKeys { it in activeKeys }.values.minOrNull()?.let { until ->
                handler.postDelayed(deliverBatch, (until - now).coerceAtLeast(1L))
            }
        }
    }

    /**
     * Reduces a notification to a [PersonEntry] when it is about a person, else null. Recognized, in
     * order: a MessagingStyle (any chat app; newest message + its sender), a call / missed call, a
     * system-flagged conversation or CATEGORY_MESSAGE (sender = title), and mail — CATEGORY_EMAIL
     * or any notification from a mail client (sender = title, subject = text). Group summaries and
     * ongoing notifications (an active call, "now playing") are skipped.
     */
    private fun personEntry(
        sbn: StatusBarNotification, serial: Long, ranking: RankingMap?, tmp: Ranking,
    ): PersonEntry? {
        val n = sbn.notification ?: return null
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return null
        if ((n.flags and Notification.FLAG_ONGOING_EVENT) != 0) return null
        val extras = n.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        var subject: String? = null
        val ranked = ranking?.getRanking(sbn.key, tmp) == true
        // Ranking's conversation APIs are public from Android 12. Android 11 still uses the
        // MessagingStyle, category and title fallbacks below to identify people and batch messages.
        val conversation = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ranked && tmp.isConversation
        val shortcutLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ranked) {
            tmp.conversationShortcutInfo?.shortLabel?.toString()
        } else null

        var name: String
        var preview: String? = text
        var count = 1
        var icon: android.graphics.drawable.Icon? = null
        var uri: String? = null
        var sender: String? = null
        // A chat app's large icon is the contact's or group's picture; a dialer's, the caller's.
        val largeIcon = runCatching { n.getLargeIcon() }.getOrNull()
        val kind: PersonEventKind
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        when {
            style != null -> {
                // The style also carries the user's own replies: they must not count, name the tile
                // or be its preview.
                val messages = style.messages.filter { !it.text.isNullOrBlank() && !isOwnMessage(it.person, style.user) }
                if (messages.isEmpty()) return null
                val last = messages.last()
                val groupTitle = style.conversationTitle?.toString()?.trim()
                    ?.takeIf { style.isGroupConversation && it.isNotEmpty() }
                val lastSender = last.person?.name?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                name = groupTitle ?: lastSender.orEmpty().ifEmpty { shortcutLabel ?: title }
                preview = last.text?.toString()?.trim()
                count = messages.size
                // The tile is the group when there is one, so its picture beats the sender's.
                val personIcon = last.person?.icon?.toIcon(this)
                icon = if (groupTitle != null) largeIcon ?: personIcon else personIcon ?: largeIcon
                if (groupTitle != null) sender = lastSender
                uri = last.person?.uri
                kind = PersonEventKind.MESSAGE
            }
            n.category == Notification.CATEGORY_MISSED_CALL || n.category == Notification.CATEGORY_CALL -> {
                // Dialers disagree on which field carries the caller: Google's "Missed call" / "Mikko"
                // vs. Samsung's "Mikko" / "Missed call". The people list settles it when present;
                // otherwise the field that reads like the generic label is the label.
                val person = runCatching {
                    @Suppress("DEPRECATION")
                    extras.getParcelableArrayList<android.app.Person>(Notification.EXTRA_PEOPLE_LIST)?.firstOrNull()
                }.getOrNull()
                val swap = MessageHeuristics.looksLikeCallLabel(title) && !text.isNullOrEmpty() &&
                    !MessageHeuristics.looksLikeCallLabel(text)
                name = person?.name?.toString()?.trim().orEmpty().ifEmpty { if (swap) text.orEmpty() else title }
                preview = if (swap) title else text
                icon = person?.icon ?: largeIcon
                uri = person?.uri
                kind = PersonEventKind.MISSED_CALL
            }
            conversation || n.category == Notification.CATEGORY_MESSAGE -> {
                name = shortcutLabel ?: title
                icon = largeIcon
                kind = PersonEventKind.MESSAGE
            }
            n.category == Notification.CATEGORY_EMAIL || (sbn.packageName in mailPackages && n.category == null) -> {
                // A mail client's other notices ("Syncing…", "Sending…") carry no sender/subject pair
                // or are ongoing, and its calendar reminders declare their own category; a real mail
                // has a sender and a subject and, Gmail included, usually no category at all.
                if (title.isEmpty() || text == null) return null
                name = title
                // Mail clients put the subject in the text and the body's first lines in the
                // expanded (big) text; show the subject as a title line and the body under it.
                subject = text
                preview = bigText?.removePrefix(text)?.trim()?.takeIf { it.isNotEmpty() } ?: text
                kind = PersonEventKind.EMAIL
            }
            else -> return null
        }
        if (name.isBlank()) return null

        val reply = replyAction(n, conversationOnly = true)
        val callBack = n.actions
            ?.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_CALL }
            ?.actionIntent
        return PersonEntry(
            key = sbn.key,
            name = name,
            title = subject,
            text = preview,
            postTime = sbn.postTime,
            packageName = sbn.packageName,
            userSerial = serial,
            kind = kind,
            count = count,
            contentIntent = n.contentIntent,
            autoCancel = (n.flags and Notification.FLAG_AUTO_CANCEL) != 0,
            reply = reply,
            callBack = callBack,
            personIcon = icon,
            sender = sender,
            personUri = uri,
        )
    }

    /** Any other notification as an entry under its app: label as the name, title + text shown. */
    private fun appEntry(sbn: StatusBarNotification, serial: Long): PersonEntry? {
        val n = sbn.notification ?: return null
        // An empty incoming MessagingStyle is deliberately absent, not an ordinary app notice.
        if (NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) != null) return null
        val extras = n.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val body = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            ?: extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        // Some apps repeat the title at the start of the text; the tile already shows the title.
        val text = if (title != null && body != null) body.removePrefix(title).trim().ifEmpty { body } else body
        if (title == null && text == null) return null
        val label = appLabels.getOrPut(sbn.packageName) {
            runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
            }.getOrDefault(sbn.packageName)
        }
        val reply = replyAction(n, conversationOnly = false)
        return PersonEntry(
            key = sbn.key,
            name = label,
            groupKey = "app:${sbn.packageName}/$serial",
            title = title,
            text = text,
            postTime = sbn.postTime,
            packageName = sbn.packageName,
            userSerial = serial,
            kind = PersonEventKind.APP,
            contentIntent = n.contentIntent,
            autoCancel = (n.flags and Notification.FLAG_AUTO_CANCEL) != 0,
            reply = reply,
        )
    }

    /** App labels by package, filled lazily; a label rarely changes while the listener lives. */
    private val appLabels = HashMap<String, String>()

    private fun refreshMailPackages() {
        packageRefreshJob?.cancel()
        packageRefreshJob = scope.launch {
            val packages = withContext(Dispatchers.IO) { queryMailPackages() }
            if (!connected) return@launch
            mailPackages = packages
            refreshWithRetries()
        }
    }

    private fun stopPackageRefresh() {
        packageRefreshJob?.cancel()
        packageRefreshJob = null
        if (receiverRegistered) {
            unregisterReceiver(packageReceiver)
            unregisterReceiver(timeReceiver)
            receiverRegistered = false
        }
    }

    override fun onDestroy() {
        connected = false
        handler.removeCallbacksAndMessages(null)
        stopPackageRefresh()
        scope.cancel()
        super.onDestroy()
    }

    /** The installed apps that offer to compose mail (handle mailto:), i.e. the mail clients. */
    private fun queryMailPackages(): Set<String> = runCatching {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:someone@example.com"))
        packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }
            .filter { it != packageName }
            .toSet()
    }.getOrDefault(emptySet())

    /**
     * The first free-text RemoteInput action, as a [ReplyAction]. For a person's notification only
     * a reply (or an unlabelled) semantic counts — a chat app's "mark as read" with a text field
     * must not become the tile's reply; an app tile takes any text input it offers.
     */
    private fun replyAction(n: Notification, conversationOnly: Boolean): ReplyAction? =
        n.actions?.firstNotNullOfOrNull { action ->
            val input = action.remoteInputs?.firstOrNull { it.allowFreeFormInput } ?: return@firstNotNullOfOrNull null
            val semantic = action.semanticAction
            if (conversationOnly && semantic != Notification.Action.SEMANTIC_ACTION_REPLY &&
                semantic != Notification.Action.SEMANTIC_ACTION_NONE
            ) return@firstNotNullOfOrNull null
            action.actionIntent?.let { ReplyAction(it, input) }
        }

    /** A message without a sender (legacy style) or from the style's own user is the user's. The
     *  persons come from separate bundles, so they are matched by key, else uri, else name. */
    private fun isOwnMessage(person: Person?, user: Person): Boolean {
        if (person == null) return true
        person.key?.let { return it == user.key }
        person.uri?.let { return it == user.uri }
        return person.name?.toString() == user.name?.toString()
    }


    /**
     * Approximates SystemUI's heads-up decision (NotificationInterruptStateProvider.shouldHeadsUp): a
     * high-importance (or full-screen-intent) notification that isn't peek-suppressed. On a match the
     * system transiently reveals its own status bar over our content. A false positive only briefly
     * blanks the themed bar, so the check is deliberately lenient.
     */
    private fun isHeadsUpWorthy(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification ?: return false
        val r = Ranking()
        val ranked = runCatching { currentRanking?.getRanking(sbn.key, r) == true }.getOrDefault(false)
        val importance = if (ranked) r.importance else NotificationManager.IMPORTANCE_DEFAULT
        val peekSuppressed = ranked &&
            (r.suppressedVisualEffects and NotificationManager.Policy.SUPPRESSED_EFFECT_PEEK) != 0
        return !peekSuppressed &&
            (importance >= NotificationManager.IMPORTANCE_HIGH || n.fullScreenIntent != null)
    }

    private fun isBadgeWorthy(sbn: StatusBarNotification, ranking: RankingMap?, tmp: Ranking): Boolean {
        val n = sbn.notification ?: return false
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return false
        if (ranking?.getRanking(sbn.key, tmp) == true) {
            if (!tmp.canShowBadge()) return false
            if (tmp.channel?.id == NotificationChannel.DEFAULT_CHANNEL_ID &&
                (n.flags and Notification.FLAG_ONGOING_EVENT) != 0
            ) {
                return false
            }
        }
        val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)
        val text = n.extras?.getCharSequence(Notification.EXTRA_TEXT)
        return !title.isNullOrEmpty() || !text.isNullOrEmpty()
    }

    /**
     * Looser filter for the status-bar icons: like the system status bar, it shows a glyph for any real
     * notification — including silent / low-importance ones whose channel disables badges (Google News,
     * "now playing", etc.) and custom-view/MediaStyle ones that carry a small icon but no title/text.
     * We only drop group summaries (they duplicate their children's icons). Notably it does NOT consult
     * `canShowBadge()`, which is what the strict [isBadgeWorthy] dot filter uses.
     */
    private fun isIconWorthy(sbn: StatusBarNotification): Boolean {
        val n = sbn.notification ?: return false
        if ((n.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return false
        // A custom-RemoteViews / MediaStyle notification can carry a user-visible glyph with neither
        // EXTRA_TITLE nor EXTRA_TEXT — the system bar shows it, so we do too. Require a small icon.
        val title = n.extras?.getCharSequence(Notification.EXTRA_TITLE)
        val text = n.extras?.getCharSequence(Notification.EXTRA_TEXT)
        return !title.isNullOrEmpty() || !text.isNullOrEmpty() || n.smallIcon != null
    }
}
