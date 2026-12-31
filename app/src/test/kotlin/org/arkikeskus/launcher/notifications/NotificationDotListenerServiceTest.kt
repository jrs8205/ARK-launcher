package org.arkikeskus.launcher.notifications

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.service.notification.NotificationListenerService.Ranking
import android.service.notification.NotificationListenerService.RankingMap
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import coil3.ImageLoader
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.runCurrent
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import org.arkikeskus.launcher.data.profile.HomeProfileFiles
import org.arkikeskus.launcher.data.profile.HomeProfileKeys
import org.arkikeskus.launcher.data.profile.ProfiledPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.arkikeskus.launcher.data.AppLabelCache
import org.arkikeskus.launcher.data.AppLabelStore
import org.arkikeskus.launcher.data.IconPackRepository
import org.arkikeskus.launcher.data.LauncherAppsSource
import org.arkikeskus.launcher.data.NotificationBadgeRepository
import org.arkikeskus.launcher.data.PersonEntry
import org.arkikeskus.launcher.data.PrivateSpaceRepository
import org.arkikeskus.launcher.data.ProfileKind
import org.arkikeskus.launcher.data.ProfileSnapshot
import org.arkikeskus.launcher.data.ProfileSystem
import org.arkikeskus.launcher.data.SettingsRepository
import org.arkikeskus.launcher.data.WorkProfileRepository
import org.junit.Before
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowNotificationListenerService
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter.from
import javax.inject.Provider

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationDotListenerServiceTest {
    private lateinit var service: NotificationDotListenerService
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val me = Person.Builder().setName("Me").setKey("self").build()
    private val anna = Person.Builder().setName("Anna").setKey("anna").build()

    private val store = MemoryStore()

    private class MemoryStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        override val data = MutableStateFlow(initial)
        @Volatile var waitForWrite: CompletableDeferred<Unit>? = null
        var attempted = 0
        val written = MutableStateFlow(0)
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            attempted++
            waitForWrite?.also { waitForWrite = null }?.await()
            return transform(data.value).also {
                data.value = it
                written.value++
            }
        }
    }

    @Before fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // The parser and callback are exercised without binding a real notification listener.
        service = NotificationDotListenerService()
        ReflectionHelpers.callInstanceMethod<Unit>(service, "attachBaseContext", from(Context::class.java, context))
        service.badgeRepository = NotificationBadgeRepository()
        service.settingsRepository = SettingsRepository(store)
        service.privateSpace = privateSpace(own)
    }

    @After fun tearDown() {
        service.onDestroy()
        repositoryScope.cancel()
        Dispatchers.resetMain()
    }

    private val own = ProfileSnapshot(0, ProfileKind.Own, badged = false, paused = false)
    private val repositoryScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())

    /** The platform's profiles as a test steers them: [list] is what a snapshot answers, [changed] a broadcast. */
    private class Profiles(var list: List<ProfileSnapshot>) : ProfileSystem {
        val changed = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        override fun snapshot(): List<ProfileSnapshot> = list
        override fun changes(): Flow<Unit> = changed
        override fun requestQuietMode(serial: Long, enabled: Boolean): Boolean = error("unused")
        override fun privateSpaceEntryHidden(serial: Long): Boolean? = null
        override fun privateInstallSender(serial: Long): android.content.IntentSender? = null
        override fun privateSettingsTarget(): org.arkikeskus.launcher.data.PrivateSettingsTarget? = null
    }

    /** The private space repository of a device with [profiles] (it reads them once, when it is made). */
    private fun privateSpace(vararg profiles: ProfileSnapshot): PrivateSpaceRepository = privateSpace(Profiles(profiles.toList()))

    private fun privateSpace(system: ProfileSystem): PrivateSpaceRepository {
        val labels = AppLabelCache(object : AppLabelStore {
            override suspend fun read(locale: String): Map<String, String> = emptyMap()
            override suspend fun write(locale: String, labels: Map<String, String>) = Unit
        })
        val source = LauncherAppsSource(context, IconPackRepository(context), Provider<ImageLoader> { error("unused") }, labels, system)
        return PrivateSpaceRepository(system, WorkProfileRepository(system, repositoryScope), source, service.settingsRepository, repositoryScope)
    }

    @Config(sdk = [35])
    @Test fun aDelayedSaveCannotPutARemovedKeyBack() = runTest {
        enableBatch()
        val before = store.attempted
        val resume = CompletableDeferred<Unit>()
        store.waitForWrite = resume
        val keys = ReflectionHelpers.getField<MutableMap<String, Long>>(service, "heldUntil")
        keys["first"] = 123L
        ReflectionHelpers.callInstanceMethod<Unit>(service, "persistHeld")
        runCurrent()
        assertThat(store.attempted).isEqualTo(before + 1)
        keys.clear()
        ReflectionHelpers.callInstanceMethod<Unit>(service, "persistHeld")
        runCurrent()
        resume.complete(Unit)
        withTimeout(5_000) { store.written.first { it >= before + 2 } }
        assertThat(service.settingsRepository.heldNotifications.first()).isEmpty()
    }

    @Config(sdk = [35])
    @Test fun aSaveRetryAfterAProfileReadFailureCannotPutARemovedKeyBack() = runTest {
        val main = MemoryStore(mutablePreferencesOf(
            longPreferencesKey(HomeProfileKeys.ACTIVE) to 2L,
            stringPreferencesKey(HomeProfileKeys.LIST) to "1\t\n2\tWork",
        ))
        var reads = 0
        val own = object : DataStore<Preferences> {
            override val data = flow {
                if (++reads == 1) throw java.io.IOException("profile temporarily unreadable")
                emit(emptyPreferences())
            }
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = error("shared only")
        }
        val view = ProfiledPreferences(main, object : HomeProfileFiles {
            override fun store(profileId: Long) = own
            override suspend fun ids() = listOf(2L)
            override suspend fun delete(profileId: Long) = Unit
        })
        service.settingsRepository = SettingsRepository(view)
        val hold = ReflectionHelpers.getField<Mutex>(view, "hold")
        enableBatch()
        hold.lock()
        val message = chat(true)
        post(message)
        runCurrent()
        assertThat(reads).isEqualTo(1)
        service.onNotificationRemoved(message, null, 0)
        runCurrent()
        hold.unlock()
        runCurrent()
        assertThat(main.written.value).isAtLeast(2)
        assertThat(service.settingsRepository.heldNotifications.first()).isEmpty()
    }

    private fun enableBatch() {
        ReflectionHelpers.setField(service, "connected", true)
        ReflectionHelpers.setField(service, "heldLoaded", true)
        ReflectionHelpers.setField(service, "settingsReady", true)
        ReflectionHelpers.setField(service, "batchEnabled", true)
        val time = java.time.LocalTime.now()
        ReflectionHelpers.setField(service, "batchTimes", listOf((time.hour * 60 + time.minute + 60) % 1440))
    }

    private fun post(notification: StatusBarNotification) {
        service.cancelNotification(notification.key)
        Shadow.extract<ShadowNotificationListenerService>(service).addActiveNotification(notification)
        service.onNotificationPosted(notification)
    }

    private fun sbn(notification: Notification) = StatusBarNotification(
        "chat.app", "chat.app", 1, null, 1000, 0, 0, notification, Process.myUserHandle(), System.currentTimeMillis(),
    )

    private fun person(notification: StatusBarNotification): PersonEntry? = ReflectionHelpers.callInstanceMethod(
        service, "personEntry", from(StatusBarNotification::class.java, notification),
        from(Long::class.javaPrimitiveType!!, 0L), from(RankingMap::class.java, null), from(Ranking::class.java, Ranking()),
    )

    private fun app(notification: StatusBarNotification): PersonEntry? = ReflectionHelpers.callInstanceMethod(
        service, "appEntry", from(StatusBarNotification::class.java, notification), from(Long::class.javaPrimitiveType!!, 0L),
    )

    private fun chat(vararg incoming: Boolean): StatusBarNotification {
        val style = NotificationCompat.MessagingStyle(me)
        incoming.forEachIndexed { i, other -> style.addMessage(if (other) "Incoming" else "My reply", i.toLong(), if (other) anna else me) }
        return sbn(NotificationCompat.Builder(context, "chat").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Me").setContentText("My reply").setStyle(style).build())
    }

    @Test fun ownRepliesCannotReappearThroughPersonOrAppFallback() {
        val own = chat(false)
        assertThat(person(own)).isNull()
        assertThat(app(own)).isNull()
    }

    @Test fun mixedConversationKeepsOnlyIncomingTextAndCount() {
        val entry = person(chat(true, false))!!
        assertThat(entry.name).isEqualTo("Anna")
        assertThat(entry.text).isEqualTo("Incoming")
        assertThat(entry.count).isEqualTo(1)
    }

    @Test fun mailKeepsCodeSubjectForBatchDecision() {
        val email = sbn(NotificationCompat.Builder(context, "mail").setCategory(Notification.CATEGORY_EMAIL)
            .setContentTitle("Sender").setContentText("Your verification code is 123456")
            .setStyle(NotificationCompat.BigTextStyle().bigText("This code expires in 10 minutes")).build())
        enableBatch()
        ReflectionHelpers.callInstanceMethod<Unit>(service, "holdForBatch", from(StatusBarNotification::class.java, email))
        assertThat(person(email)!!.title).isEqualTo("Your verification code is 123456")
        assertThat(ReflectionHelpers.getField<Map<String, Long>>(service, "heldUntil")).isEmpty()
    }

    @Test fun batchingDoesNotLoseHeadsUpSignalOrOnlyAlertOnceBookkeeping() {
        val pending = PendingIntent.getActivity(context, 0, Intent("test.open"), PendingIntent.FLAG_IMMUTABLE)
        val notification = sbn(NotificationCompat.Builder(context, "chat")
            .setCategory(Notification.CATEGORY_MESSAGE).setContentTitle("Anna").setContentText("Hello")
            .setFullScreenIntent(pending, true).setOnlyAlertOnce(true).build())
        enableBatch()
        post(notification)
        val first = service.badgeRepository.headsUp.value
        assertThat(first).isGreaterThan(0L)
        assertThat(service.badgeRepository.people.value.single().held).isTrue()
        assertThat(ReflectionHelpers.getField<Set<String>>(service, "alertedKeys")).contains(notification.key)
        service.onNotificationPosted(notification)
        assertThat(service.badgeRepository.headsUp.value).isEqualTo(first)
    }

    @Test fun sameKeyUpdateFromNewlyPinnedPersonIsDeliveredAndStaysActiveInAndroid() {
        enableBatch()
        val first = chat(true)
        post(first)
        assertThat(service.badgeRepository.people.value.single().held).isTrue()
        assertThat(service.badgeRepository.icons.value).isEmpty()
        assertThat(service.activeNotifications.map { it.key }).contains(first.key)
        ReflectionHelpers.setField(service, "vipKeys", setOf("anna"))
        // A pin alone leaves the old message waiting.
        ReflectionHelpers.callInstanceMethod<Unit>(service, "refresh")
        assertThat(service.badgeRepository.people.value.single().held).isTrue()
        post(chat(true, true))
        assertThat(service.badgeRepository.people.value.single().held).isFalse()
        assertThat(service.badgeRepository.icons.value).hasSize(1)
    }

    @Test fun expiredLocalHoldDeliversOnWakeWithoutAnotherNotification() {
        enableBatch()
        val first = chat(true)
        post(first)
        val held = ReflectionHelpers.getField<MutableMap<String, Long>>(service, "heldUntil")
        held[first.key] = System.currentTimeMillis() - 1
        ReflectionHelpers.getField<BroadcastReceiver>(service, "timeReceiver")
            .onReceive(context, Intent(Intent.ACTION_SCREEN_ON))
        assertThat(service.badgeRepository.people.value.single().held).isFalse()
        assertThat(service.badgeRepository.icons.value).hasSize(1)
        assertThat(held).isEmpty()
    }

    // The private space. Its notifications are not read at all: no dot, no status icon, no row in the
    // notifications widget, no people tile, and above all no key in the batch delivery's stored map.

    private val privateUser: UserHandle = UserHandle.getUserHandleForUid(11 * 100_000)

    private fun aDeviceWithAPrivateSpace() =
        aDeviceWith(ProfileSnapshot(11, ProfileKind.Private, badged = false, paused = false))

    /** The own user and [others], each a profile the user manager answers for, as the platform types them. */
    private fun aDeviceWith(vararg others: ProfileSnapshot) {
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.addUser(0, "Owner", 0)
        others.forEach { users.addProfile(0, it.serial.toInt(), "Profile ${it.serial}", 0) }
        service.privateSpace = privateSpace(own, *others)
        ReflectionHelpers.setField(service, "connected", true)
        ReflectionHelpers.setField(service, "heldLoaded", true)
        ReflectionHelpers.setField(service, "settingsReady", true)
    }

    /** An incoming message of chat.app, the app of the personal [chat], posted in the profile of [user]. */
    private fun chatOf(user: UserHandle): StatusBarNotification {
        val style = NotificationCompat.MessagingStyle(me).addMessage("A private word", 1L, anna)
        val notification = NotificationCompat.Builder(context, "chat").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setCategory(Notification.CATEGORY_MESSAGE).setContentTitle("Anna").setContentText("A private word")
            .setStyle(style).build()
        return StatusBarNotification(
            "chat.app", "chat.app", 7, null, user.hashCode() * 100_000 + 1000, 0, 0, notification, user, System.currentTimeMillis(),
        )
    }

    private suspend fun awaitStored(vararg keys: String) = withContext(Dispatchers.Default) {
        withTimeout(10_000) {
            // An empty store before the first save is not evidence that a private key stayed out.
            ReflectionHelpers.getField<Mutex>(service, "heldWrites").withLock { }
            val stored = service.settingsRepository.heldNotifications.first { it.keys == keys.toSet() }
            assertThat(stored.keys).containsExactlyElementsIn(keys.toList())
        }
    }

    private fun held(): Map<String, Long> = ReflectionHelpers.getField(service, "heldUntil")

    @Config(sdk = [35])
    @Test fun aPrivateSpacesNotificationIsNotRead() {
        aDeviceWithAPrivateSpace()
        val private = chatOf(privateUser)

        post(private)

        assertThat(service.badgeRepository.badges.value).isEmpty()
        assertThat(service.badgeRepository.icons.value).isEmpty()
        assertThat(service.badgeRepository.people.value).isEmpty()

        service.onNotificationRemoved(private, null, 0)
        assertThat(service.badgeRepository.people.value).isEmpty()
    }

    @Config(sdk = [35])
    @Test fun thePersonalTwinOfAPrivateAppIsReadAsBefore() {
        aDeviceWithAPrivateSpace()

        post(chatOf(privateUser))
        post(chat(true))

        assertThat(service.badgeRepository.badges.value).containsExactly("chat.app/0", 1)
        assertThat(service.badgeRepository.icons.value.map { it.userSerial }).containsExactly(0L)
        assertThat(service.badgeRepository.people.value).hasSize(1)
    }

    @Config(sdk = [35])
    @Test fun aPrivateNotificationIsNeverHeldForBatchDeliveryOrStored() = runTest {
        aDeviceWithAPrivateSpace()
        enableBatch()

        post(chatOf(privateUser))

        assertThat(held()).isEmpty()
        awaitStored()

        // The same message of the personal app waits and is stored, as before.
        val personal = chat(true)
        post(personal)
        assertThat(held().keys).containsExactly(personal.key)
        awaitStored(personal.key)
    }

    @Config(sdk = [35])
    @Test fun aPrivateKeyAnOlderVersionStoredIsForgottenAtOnce() = runTest {
        aDeviceWithAPrivateSpace()
        enableBatch()
        // Before this version a private message was held like any other, and its key written to the settings.
        val private = chatOf(privateUser)
        val later = System.currentTimeMillis() + 3_600_000
        service.settingsRepository.setHeldNotifications(mapOf(private.key to later))
        ReflectionHelpers.getField<MutableMap<String, Long>>(service, "heldUntil")[private.key] = later
        Shadow.extract<ShadowNotificationListenerService>(service).addActiveNotification(private)

        ReflectionHelpers.callInstanceMethod<Unit>(service, "refresh")

        assertThat(held()).isEmpty()
        awaitStored()
        assertThat(service.badgeRepository.people.value).isEmpty()
    }

    @Config(sdk = [35])
    @Test fun aNotificationOfAProfileOfUnknownKindIsNotReadEither() {
        // Its serial reads fine, but the platform does not say what it is: it may be a private space.
        aDeviceWith(ProfileSnapshot(12, ProfileKind.Unknown, badged = true, paused = false))

        post(chatOf(UserHandle.getUserHandleForUid(12 * 100_000)))

        assertThat(service.badgeRepository.badges.value).isEmpty()
        assertThat(service.badgeRepository.icons.value).isEmpty()
        assertThat(service.badgeRepository.people.value).isEmpty()
    }

    /** The stores and the profile read answer from their own threads: waits, bounded, for [condition]. */
    private fun await(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for $what" }
            Thread.sleep(20)
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }

    @Config(sdk = [35])
    @Test fun aNewWorkProfilesNotificationIsReadOnceTheProfileIsKnownForOne() {
        // A work profile was added a moment ago: Android can deliver its first notification before the launcher
        // has read what the profile is.
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 10, "Work", 0)
        val profiles = Profiles(listOf(own))
        service.privateSpace = privateSpace(profiles)
        service.onListenerConnected()
        val fromWork = chatOf(UserHandle.getUserHandleForUid(10 * 100_000))

        post(fromWork)
        // Not placed yet, so left alone: it might have been a private space.
        assertThat(service.badgeRepository.badges.value).isEmpty()
        assertThat(service.badgeRepository.people.value).isEmpty()

        // The launcher has now read the new profile: a work profile.
        profiles.list = listOf(own, ProfileSnapshot(10, ProfileKind.Managed, badged = false, paused = false))
        profiles.changed.tryEmit(Unit)

        // Nothing new is posted: the notification that waited is read because the profile's kind is known.
        await("the work notification in people") { service.badgeRepository.people.value.size == 1 }
        assertThat(service.badgeRepository.badges.value).containsExactly("chat.app/10", 1)
    }

    @Config(sdk = [35])
    @Test fun aNewWorkProfilesMessageThatWaitedIsHeldForBatchDeliveryLikeAnyOther() = runTest {
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 10, "Work", 0)
        val profiles = Profiles(listOf(own))
        service.privateSpace = privateSpace(profiles)
        service.onListenerConnected()
        enableBatch()
        val fromWork = chatOf(UserHandle.getUserHandleForUid(10 * 100_000))

        // Posted while the profile is unplaced: left alone, so the batch decision of a post is not made either.
        val release = CompletableDeferred<Unit>()
        store.waitForWrite = release
        post(fromWork)
        assertThat(held()).isEmpty()

        profiles.list = listOf(own, ProfileSnapshot(10, ProfileKind.Managed, badged = false, paused = false))
        profiles.changed.tryEmit(Unit)

        // Known for a work profile: the message gets the decision it missed, and waits for the delivery time. It
        // must not show at once in the dots, the status bar and the widgets only because its profile was new.
        await("the work message as a waiting tile") { service.badgeRepository.people.value.size == 1 }
        assertThat(service.badgeRepository.people.value.single().held).isTrue()
        assertThat(held().keys).containsExactly(fromWork.key)
        assertThat(service.badgeRepository.badges.value).isEmpty()
        assertThat(service.badgeRepository.icons.value).isEmpty()
        release.complete(Unit)
        awaitStored(fromWork.key)
    }

    @Config(sdk = [35])
    @Test fun aMessageThatWaitedCountsAsAlertedSoItsUpdateDoesNotBlankTheStatusBarAgain() {
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 10, "Work", 0)
        val profiles = Profiles(listOf(own))
        service.privateSpace = privateSpace(profiles)
        service.onListenerConnected()
        val workUser = UserHandle.getUserHandleForUid(10 * 100_000)
        val pending = PendingIntent.getActivity(context, 0, Intent("test.open"), PendingIntent.FLAG_IMMUTABLE)
        // A heads-up that alerts only once, posted while its profile is unplaced: Android showed it, the launcher
        // left it alone.
        val call = StatusBarNotification(
            "chat.app", "chat.app", 9, null, 1_001_000, 0, 0,
            NotificationCompat.Builder(context, "chat").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setCategory(Notification.CATEGORY_MESSAGE).setContentTitle("Anna").setContentText("Hello")
                .setFullScreenIntent(pending, true).setOnlyAlertOnce(true).build(),
            workUser, System.currentTimeMillis(),
        )
        post(call)
        assertThat(service.badgeRepository.headsUp.value).isEqualTo(0L)

        profiles.list = listOf(own, ProfileSnapshot(10, ProfileKind.Managed, badged = false, paused = false))
        profiles.changed.tryEmit(Unit)
        await("the work notification") { service.badgeRepository.badges.value.isNotEmpty() }

        // Its app updates it under the same key: Android does not alert again, so the themed status bar must not
        // be blanked as for a new heads-up.
        service.onNotificationPosted(call)
        assertThat(service.badgeRepository.headsUp.value).isEqualTo(0L)
        assertThat(ReflectionHelpers.getField<Set<String>>(service, "alertedKeys")).contains(call.key)
    }

    /** A work profile the user manager knows and the launcher's snapshot does not yet; the listener is connected. */
    private fun aWorkProfileNotPlacedYet(): Profiles {
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 10, "Work", 0)
        val profiles = Profiles(listOf(own))
        service.privateSpace = privateSpace(profiles)
        service.onListenerConnected()
        return profiles
    }

    private val workUser: UserHandle = UserHandle.getUserHandleForUid(10 * 100_000)

    private fun placeAsWork(profiles: Profiles) {
        profiles.list = listOf(own, ProfileSnapshot(10, ProfileKind.Managed, badged = false, paused = false))
        profiles.changed.tryEmit(Unit)
        await("the work profile known") {
            !service.privateSpace.mustLeaveNoTrace(workUser, context.getSystemService(UserManager::class.java))
        }
        repeat(10) { Thread.sleep(20); shadowOf(android.os.Looper.getMainLooper()).idle() }
    }

    @Config(sdk = [35])
    @Test fun aFetchThatComesBackEmptyWhenTheProfileIsPlacedLosesNoWaitingMessage() = runTest {
        val profiles = aWorkProfileNotPlacedYet()
        enableBatch()
        val fromWork = chatOf(workUser)
        post(fromWork)
        val listener = Shadow.extract<ShadowNotificationListenerService>(service)
        // The fetch that follows the profile's placing fails: Android hands back nothing (an empty array on a
        // Binder error), although the notification is still there.
        service.cancelNotification(fromWork.key)

        placeAsWork(profiles)

        // The next fetch works. The message that waited still gets the decisions its post skipped, before it is
        // shown: it waits for the delivery time, and it counts as alerted.
        listener.addActiveNotification(fromWork)
        ReflectionHelpers.callInstanceMethod<Unit>(service, "refresh")

        assertThat(service.badgeRepository.people.value.single().held).isTrue()
        assertThat(held().keys).containsExactly(fromWork.key)
        assertThat(service.badgeRepository.badges.value).isEmpty()
        assertThat(service.badgeRepository.icons.value).isEmpty()
        assertThat(ReflectionHelpers.getField<Set<String>>(service, "alertedKeys")).contains(fromWork.key)
    }

    @Config(sdk = [35])
    @Test fun aMessageThatWaitedIsNotShownBeforeTheSettingsCanDecideIt() = runTest {
        val profiles = aWorkProfileNotPlacedYet()
        // The stored settings are not read yet (the first moments after the listener connects).
        ReflectionHelpers.setField(service, "settingsReady", false)
        val fromWork = chatOf(workUser)
        post(fromWork)

        placeAsWork(profiles)

        // Placed, but whether batch delivery holds it is not known yet: it is not shown undecided.
        assertThat(service.badgeRepository.people.value).isEmpty()
        assertThat(service.badgeRepository.badges.value).isEmpty()

        // The settings arrive, with batch delivery on: now it is decided, and waits.
        enableBatch()
        ReflectionHelpers.callInstanceMethod<Unit>(service, "refresh")
        assertThat(service.badgeRepository.people.value.single().held).isTrue()
        assertThat(held().keys).containsExactly(fromWork.key)
        assertThat(service.badgeRepository.badges.value).isEmpty()
    }

    @Config(sdk = [35])
    @Test fun anUpdateOfAMessageThatStillWaitsForItsDecisionsIsNotAFirstHeadsUp() {
        val profiles = aWorkProfileNotPlacedYet()
        // The stored settings are not read yet, so the refresh that follows the placing decides nothing.
        ReflectionHelpers.setField(service, "settingsReady", false)
        val pending = PendingIntent.getActivity(context, 0, Intent("test.open"), PendingIntent.FLAG_IMMUTABLE)
        // A heads-up that alerts only once, posted while its profile is unplaced: Android showed it, the launcher
        // left it alone.
        val call = StatusBarNotification(
            "chat.app", "chat.app", 9, null, 1_001_000, 0, 0,
            NotificationCompat.Builder(context, "chat").setSmallIcon(android.R.drawable.ic_dialog_info)
                .setCategory(Notification.CATEGORY_MESSAGE).setContentTitle("Anna").setContentText("Hello")
                .setFullScreenIntent(pending, true).setOnlyAlertOnce(true).build(),
            workUser, System.currentTimeMillis(),
        )
        post(call)
        assertThat(service.badgeRepository.headsUp.value).isEqualTo(0L)

        placeAsWork(profiles)

        // Its app updates it under the same key before any refresh has decided it: Android does not alert again,
        // so the themed status bar must not be blanked as for a new heads-up.
        service.onNotificationPosted(call)
        assertThat(service.badgeRepository.headsUp.value).isEqualTo(0L)
        assertThat(ReflectionHelpers.getField<Set<String>>(service, "alertedKeys")).contains(call.key)
    }

    @Config(sdk = [35])
    @Test fun anUpdateOfAMessageThatStillWaitsForItsDecisionsLeavesItWaitingForThem() = runTest {
        val profiles = aWorkProfileNotPlacedYet()
        // The stored settings are not read yet, so the refresh that follows the placing decides nothing.
        ReflectionHelpers.setField(service, "settingsReady", false)
        val fromWork = chatOf(workUser)
        post(fromWork)

        placeAsWork(profiles)

        // Its app updates it under the same key. Its profile is known now, but whether batch delivery holds it
        // still cannot be decided: the update does not show it undecided either.
        post(fromWork)
        assertThat(service.badgeRepository.people.value).isEmpty()
        assertThat(service.badgeRepository.badges.value).isEmpty()
        assertThat(service.badgeRepository.icons.value).isEmpty()

        // The settings arrive, with batch delivery on: now it is decided, and waits like any other message.
        enableBatch()
        ReflectionHelpers.callInstanceMethod<Unit>(service, "refresh")
        assertThat(service.badgeRepository.people.value.single().held).isTrue()
        assertThat(held().keys).containsExactly(fromWork.key)
        assertThat(service.badgeRepository.badges.value).isEmpty()
        assertThat(service.badgeRepository.icons.value).isEmpty()
        assertThat(ReflectionHelpers.getField<Set<String>>(service, "alertedKeys")).contains(fromWork.key)
    }

    @Config(sdk = [35])
    @Test fun aNotificationThatWasReadAtItsPostIsNotDecidedAgainWhenTheProfilesChange() = runTest {
        // A personal message already delivered (its hold was released): a profile appearing elsewhere must not
        // put it back to waiting.
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 10, "Work", 0)
        val profiles = Profiles(listOf(own))
        service.privateSpace = privateSpace(profiles)
        service.onListenerConnected()
        enableBatch()
        val personal = chat(true)
        post(personal)
        assertThat(held().keys).containsExactly(personal.key)
        ReflectionHelpers.getField<MutableMap<String, Long>>(service, "heldUntil").remove(personal.key) // delivered
        ReflectionHelpers.callInstanceMethod<Unit>(service, "refresh")
        assertThat(service.badgeRepository.badges.value).containsExactly("chat.app/0", 1)

        profiles.list = listOf(own, ProfileSnapshot(10, ProfileKind.Managed, badged = false, paused = false))
        profiles.changed.tryEmit(Unit)
        await("the work profile known") { !service.privateSpace.mustLeaveNoTrace(UserHandle.getUserHandleForUid(10 * 100_000), context.getSystemService(UserManager::class.java)) }
        repeat(10) { Thread.sleep(20); shadowOf(android.os.Looper.getMainLooper()).idle() }

        assertThat(held()).isEmpty()
        assertThat(service.badgeRepository.badges.value).containsExactly("chat.app/0", 1)
    }

    @Config(sdk = [35])
    @Test fun aNewPrivateSpacesNotificationStaysUnreadWhenTheProfileIsKnown() {
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 11, "Private", 0)
        val profiles = Profiles(listOf(own))
        service.privateSpace = privateSpace(profiles)
        service.onListenerConnected()
        post(chatOf(privateUser))
        post(chat(true)) // and a personal one, to see the re-read happen

        profiles.list = listOf(own, ProfileSnapshot(11, ProfileKind.Private, badged = false, paused = false))
        profiles.changed.tryEmit(Unit)
        await("the private profile known") { service.privateSpace.isPrivate(11) }
        repeat(10) { Thread.sleep(20); shadowOf(android.os.Looper.getMainLooper()).idle() }

        assertThat(service.badgeRepository.badges.value).containsExactly("chat.app/0", 1)
        assertThat(service.badgeRepository.people.value).hasSize(1)
    }

    @Config(sdk = [35])
    @Test fun aWorkProfilesNotificationIsReadAsBefore() {
        aDeviceWith(ProfileSnapshot(10, ProfileKind.Managed, badged = false, paused = false))

        post(chatOf(UserHandle.getUserHandleForUid(10 * 100_000)))

        assertThat(service.badgeRepository.badges.value).containsExactly("chat.app/10", 1)
        assertThat(service.badgeRepository.people.value).hasSize(1)
    }

    @Config(sdk = [35])
    @Test fun aRemovedPrivateNotificationTakesAKeyAnOlderVersionStoredAlong() = runTest {
        aDeviceWithAPrivateSpace()
        enableBatch()
        val private = chatOf(privateUser)
        val later = System.currentTimeMillis() + 3_600_000
        service.settingsRepository.setHeldNotifications(mapOf(private.key to later))
        ReflectionHelpers.getField<MutableMap<String, Long>>(service, "heldUntil")[private.key] = later

        // Dismissed before any refresh saw it: it is not active any more, so only its removal can forget the key.
        service.onNotificationRemoved(private, null, 0)

        assertThat(held()).isEmpty()
        awaitStored()
    }

    @Config(sdk = [35])
    @Test fun aProfileWhoseSerialCannotBeReadCountsAsPrivate() {
        aDeviceWithAPrivateSpace()
        // A profile the user manager does not answer for: it may be a private space the launcher was not told of.
        val unknown = UserHandle.getUserHandleForUid(12 * 100_000)

        post(chatOf(unknown))

        assertThat(service.badgeRepository.badges.value).isEmpty()
        assertThat(service.badgeRepository.icons.value).isEmpty()
        assertThat(service.badgeRepository.people.value).isEmpty()
    }

    /** The shape a community post takes on Android 16+: a big picture offloaded to a content URI,
     *  null picture / large-icon keys, two plain actions, no category. */
    private fun bigPicture(title: String, text: String, id: Int): StatusBarNotification {
        val open = PendingIntent.getActivity(context, id, Intent("test.open"), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, "notifications")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(open)
            .addAction(0, "Go to community", open).addAction(0, "Turn off updates", open)
            .setStyle(NotificationCompat.BigPictureStyle()
                .bigPicture(android.graphics.drawable.Icon.createWithContentUri("content://com.android.bitmapoffload/bitmaps/$id")))
            .build()
        notification.extras.putParcelable(Notification.EXTRA_PICTURE, null)
        notification.extras.putParcelable(Notification.EXTRA_LARGE_ICON, null)
        return StatusBarNotification(
            "news.app", "news.app", 0, "tag-$id", 1000, 0, 0, notification, Process.myUserHandle(), System.currentTimeMillis(),
        )
    }

    @Test fun bigPictureAppNotificationsBecomeOneAppTile() {
        ReflectionHelpers.setField(service, "connected", true)
        ReflectionHelpers.setField(service, "heldLoaded", true)
        ReflectionHelpers.setField(service, "settingsReady", true)
        val first = bigPicture("Now in r/SEO", "Why does the favicon not show?", 1)
        val second = bigPicture("Now in r/android_beta", "Crash when entering the pin code", 2)
        assertThat(person(first)).isNull()
        assertThat(app(first)!!.title).isEqualTo("Now in r/SEO")
        post(first)
        post(second)
        val tile = service.badgeRepository.people.value.single()
        assertThat(tile.personKey).isEqualTo("app:news.app/0")
        assertThat(tile.count).isEqualTo(2)
    }

    @Test fun packageChangeRefreshesMailClassificationWithoutReconnecting() = runTest {
        enableBatch()
        val notification = sbn(NotificationCompat.Builder(context, "mail")
            .setContentTitle("Sender").setContentText("Subject").build())
        assertThat(person(notification)).isNull()
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "chat.app"
                name = "MailActivity"
                applicationInfo = ApplicationInfo().apply { packageName = "chat.app" }
            }
        }
        shadowOf(context.packageManager).addResolveInfoForIntent(
            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:someone@example.com")), resolveInfo,
        )
        ReflectionHelpers.getField<BroadcastReceiver>(service, "packageReceiver")
            .onReceive(context, Intent(Intent.ACTION_PACKAGE_ADDED, Uri.parse("package:chat.app")))
        ReflectionHelpers.getField<Job>(service, "packageRefreshJob").join()
        assertThat(person(notification)!!.name).isEqualTo("Sender")
    }

    // The screensaver's list: every notification the launcher may show, with what the screensaver needs to
    // tell an unread one from the rest. It obeys the same rules as the launcher's other surfaces.

    private fun numbered(id: Int, build: NotificationCompat.Builder.() -> Unit = {}) = StatusBarNotification(
        "chat.app", "chat.app", id, null, 1000, 0, 0,
        NotificationCompat.Builder(context, "chat").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Title $id").setContentText("Text").apply(build).build(),
        Process.myUserHandle(), 1_000L + id,
    )

    private fun screensaverKeys(): List<String> = service.badgeRepository.active.value.map { it.key }

    @Config(sdk = [35])
    @Test fun theScreensaversListCarriesEachNotificationWithItsFlags() {
        aDeviceWith()
        val plain = numbered(1)
        val ongoing = numbered(2) { setOngoing(true) }
        val summary = numbered(3) { setGroup("g").setGroupSummary(true) }

        post(plain)
        post(ongoing)
        post(summary)

        val active = service.badgeRepository.active.value.associateBy { it.key }
        assertThat(active.keys).containsExactly(plain.key, ongoing.key, summary.key)
        with(active.getValue(plain.key)) {
            assertThat(packageName).isEqualTo("chat.app")
            assertThat(postTime).isEqualTo(1_001L)
            assertThat(smallIcon).isNotNull()
            assertThat(isOngoing).isFalse()
            assertThat(isClearable).isTrue()
            assertThat(isGroupSummary).isFalse()
        }
        assertThat(active.getValue(ongoing.key).isOngoing).isTrue()
        assertThat(active.getValue(ongoing.key).isClearable).isFalse()
        assertThat(active.getValue(summary.key).isGroupSummary).isTrue()
    }

    @Config(sdk = [35])
    @Test fun aPrivateSpacesNotificationNeverReachesTheScreensaversList() {
        aDeviceWithAPrivateSpace()

        post(chatOf(privateUser))
        assertThat(screensaverKeys()).isEmpty()

        // The same app's personal twin is listed, as on every other surface.
        val personal = chat(true)
        post(personal)
        assertThat(screensaverKeys()).containsExactly(personal.key)
    }

    @Config(sdk = [35])
    @Test fun aNotificationStillLeftAloneNeverReachesTheScreensaversList() {
        val profiles = aWorkProfileNotPlacedYet()
        val fromWork = chatOf(workUser)

        post(fromWork)
        // Not placed yet: it might have been a private space.
        assertThat(screensaverKeys()).isEmpty()

        profiles.list = listOf(own, ProfileSnapshot(10, ProfileKind.Managed, badged = false, paused = false))
        profiles.changed.tryEmit(Unit)
        await("the work notification on the screensaver") { screensaverKeys() == listOf(fromWork.key) }
        assertThat(service.badgeRepository.badges.value).containsExactly("chat.app/10", 1)
    }

    @Test fun aHeldNotificationReachesTheScreensaversListOnlyWhenItIsReleased() {
        enableBatch()
        val first = chat(true)

        post(first)
        assertThat(service.badgeRepository.people.value.single().held).isTrue()
        assertThat(screensaverKeys()).isEmpty()

        ReflectionHelpers.getField<MutableMap<String, Long>>(service, "heldUntil")[first.key] = System.currentTimeMillis() - 1
        ReflectionHelpers.getField<BroadcastReceiver>(service, "timeReceiver")
            .onReceive(context, Intent(Intent.ACTION_SCREEN_ON))
        assertThat(screensaverKeys()).containsExactly(first.key)
    }

    @Config(sdk = [35])
    @Test fun theScreensaversListEmptiesWhenTheListenerDisconnects() {
        aDeviceWith()
        post(numbered(1))
        assertThat(screensaverKeys()).hasSize(1)

        service.onListenerDisconnected()

        assertThat(screensaverKeys()).isEmpty()
    }
}
