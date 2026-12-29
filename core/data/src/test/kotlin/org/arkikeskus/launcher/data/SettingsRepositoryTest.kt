package org.arkikeskus.launcher.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.arkikeskus.launcher.model.HomeProfile
import org.arkikeskus.launcher.model.LauncherSettings
import org.junit.Test

/**
 * JVM unit tests for the dock-favorites merge logic. Backed by an in-memory [DataStore] fake (no
 * file I/O), so the tests are fast, deterministic, and platform-independent.
 */
class SettingsRepositoryTest {

    @Test fun drawerChoicesReadOldAndNewBackups() = runTest {
        val repo = newRepository()
        for (enabled in listOf(false, true)) {
            repo.importRaw(mapOf("show_frequent_apps" to enabled))
            val old = repo.settings.first()
            assertThat(old.showFrequentApps).isEqualTo(enabled)
            assertThat(old.drawerKeyboard || old.newestApps || old.twoAppRows).isFalse()
        }
        repo.setDrawerKeyboard(true)
        repo.setAppsCard(true, true)
        repo.setTwoAppRows(true)
        val target = newRepository()
        target.importRaw(repo.exportRaw())
        val s = target.settings.first()
        assertThat(s.drawerKeyboard && s.newestApps && s.twoAppRows && s.showFrequentApps).isTrue()
        target.setAppsCard(true, false)
        assertThat(target.settings.first().newestApps).isFalse()
        target.setAppsCard(false, false)
        assertThat(target.settings.first().showFrequentApps).isFalse()
    }

    @Test fun shortcutEditsSurviveBackupAndCannotInjectAnotherKey() = runTest {
        val repo = newRepository()
        val key = "browser/page/0"
        repo.editShortcut(key, null, " Site\nfake/other/0\tOops ", true)
        val target = newRepository()
        target.importRaw(repo.exportRaw())
        assertThat(target.shortcutLabels.first()).containsExactly(key, "Site fake/other/0 Oops")
        target.editShortcut(key, null, "Publisher", false)
        assertThat(target.shortcutLabels.first().getValue(key)).startsWith("Site")
        target.editShortcut(key, null, " ", true)
        assertThat(target.shortcutLabels.first()).isEmpty()
    }

    @Test fun newDockAndFolderPreferencesKeepTheirBackupTypesAndProfileOwnership() = runTest {
        val own = org.arkikeskus.launcher.data.profile.HomeProfileKeys.PER_PROFILE
        val shared = org.arkikeskus.launcher.data.profile.HomeProfileKeys.SHARED
        assertThat(shared).contains("drawer_open_haptic")
        assertThat(own).containsAtLeast("folder_label_color", "dock_top_space", "dock_side_space", "dock_drawer_button")
        val saved = mapOf("folder_label_color" to 0xff42a5f5L, "dock_top_space" to 4294967296L,
            "dock_side_space" to -4294967296L, "drawer_open_haptic" to true, "dock_drawer_button" to "middle")
        val repo = newRepository()
        repo.importRaw(saved)
        val restored = repo.exportRaw()
        assertThat(restored).containsEntry("folder_label_color", 0xff42a5f5.toInt())
        assertThat(restored).containsEntry("dock_top_space", 48)
        assertThat(restored).containsEntry("dock_side_space", 0)
        assertThat(restored).containsEntry("drawer_open_haptic", true)
        assertThat(restored).containsEntry("dock_drawer_button", "middle")
    }

    @Test fun drawerFolderProfilePreferencesRoundTripAsIntegers() = runTest {
        val values = mapOf("drawer_folder_color" to 0xff123456L, "drawer_folder_opacity" to 65L,
            "drawer_folder_label_color" to 0xff123457L)
        val repository = newRepository()
        repository.importRaw(values)
        for ((key, value) in values) {
            assertThat(repository.exportRaw()).containsEntry(key, value.toInt())
            assertThat(org.arkikeskus.launcher.data.profile.HomeProfileKeys.PER_PROFILE).contains(key)
        }
    }

    @Test fun theDrawerFolderOpacityIsClampedWhenReadingAnOlderStore() = runTest {
        val store = InMemoryDataStore()
        val key = intPreferencesKey("drawer_folder_opacity")
        val repo = SettingsRepository(store)
        for ((stored, expected) in listOf(-5 to 20, 125 to 100, 63 to 65)) {
            store.edit { it[key] = stored }
            assertThat(repo.settings.first().drawerFolderOpacity).isEqualTo(expected)
        }
    }

    @Test fun drawerFolderOpacityRoundsClampsAndDefaultsOnRestore() = runTest {
        val repo = newRepository()
        for ((value, expected) in listOf(62L to 60, 63L to 65, Long.MAX_VALUE to 100, -1L to 20, "bad" to 100)) {
            repo.importRaw(mapOf("drawer_folder_opacity" to value))
            assertThat(repo.settings.first().drawerFolderOpacity).isEqualTo(expected)
        }
    }


    @Test fun movingAPinToAnAlreadyLinkedTileKeepsTheNameTheUserChose() = runTest {
        val repo = newRepository()
        val source = PinnedPerson("person:1", "Sari", number = "123")
        repo.pinPerson(source)
        repo.linkPerson("chat:2", "contact:3", "Sara Aaltonen")

        repo.linkPerson(source.key, "chat:2", "Sara A.")

        assertThat(repo.peopleAliases.first()).containsExactly("chat:2", "contact:3", source.key, "contact:3")
        assertThat(repo.pinnedPeople.first()).containsExactly(source.copy(key = "contact:3", name = "Sara A."))
    }

    @Test fun linkingTwoPinnedPeopleMovesTheContactAndAliasInOneWrite() = runTest {
        val disk = org.arkikeskus.launcher.data.profile.CountingStore()
        val repo = SettingsRepository(disk)
        val source = PinnedPerson("source", "S", "content://person/1", "123")
        val target = PinnedPerson("target", "T", number = "456")
        val third = PinnedPerson("third", "Third")
        listOf(source, target, third).forEach { repo.pinPerson(it) }
        val before = disk.writes

        repo.linkPerson(source.key, target.key, target.name)
        assertThat(repo.peopleAliases.first()).containsExactly(source.key, target.key)
        assertThat(repo.pinnedPeople.first()).containsExactly(target.copy(lookupUri = source.lookupUri), third).inOrder()
        assertThat(disk.writes - before).isEqualTo(1)
    }

    @Test
    fun `upgrade repairs page counters restored as Long by an older version before reading`() = runTest {
        val store = InMemoryDataStore()
        store.edit {
            it[longPreferencesKey("home_page")] = 2L
            it[longPreferencesKey("home_page_count")] = 4L
        }
        val repo = SettingsRepository(store)
        assertThat(repo.settings.first().homePage).isEqualTo(2)
        assertThat(repo.settings.first().homePageCount).isEqualTo(4)
        assertThat(store.data.first()[intPreferencesKey("home_page")]).isEqualTo(2)
        assertThat(store.data.first()[intPreferencesKey("home_page_count")]).isEqualTo(4)
        assertThat(SettingsRepository(store).settings.first().homePage).isEqualTo(2)
    }

    @Test
    fun `legacy page counters clamp before conversion so large Longs cannot wrap`() = runTest {
        val store = InMemoryDataStore()
        store.edit {
            it[longPreferencesKey("home_page")] = Long.MIN_VALUE
            it[longPreferencesKey("home_page_count")] = Long.MAX_VALUE
        }
        val settings = SettingsRepository(store).settings.first()
        assertThat(settings.homePage).isEqualTo(0)
        assertThat(settings.homePageCount).isEqualTo(HomeLayoutRepository.MAX_PAGES)
    }

    private fun newRepository() = SettingsRepository(InMemoryDataStore())

    /** Lock and unlock sounds: off out of the box; the switch travels in a backup, the picked sounds
     *  do not — their file permissions belong to this phone — and a restore keeps this phone's. */
    @Test
    fun lockSoundsAreOffByDefaultAndTheirSoundsStayOnThisPhone() = runTest {
        val phone = newRepository()
        assertThat(phone.settings.first().lockSoundsEnabled).isFalse()
        assertThat(phone.settings.first().lockSoundUri).isEmpty()
        assertThat(phone.settings.first().unlockSoundUri).isEmpty()

        phone.setLockSoundsEnabled(true)
        phone.setLockSoundUri("content://media/internal/audio/media/7")
        phone.setUnlockSoundUri("content://com.android.providers.downloads.documents/document/12")
        val backup = phone.exportRaw()
        assertThat(backup["lock_sounds_enabled"]).isEqualTo(true)
        assertThat(backup).doesNotContainKey("lock_sound_uri")
        assertThat(backup).doesNotContainKey("unlock_sound_uri")

        phone.importRaw(mapOf("lock_sounds_enabled" to false, "lock_sound_uri" to "content://elsewhere/1"))
        val restored = phone.settings.first()
        assertThat(restored.lockSoundsEnabled).isFalse()
        assertThat(restored.lockSoundUri).isEqualTo("content://media/internal/audio/media/7")
        assertThat(restored.unlockSoundUri).isEqualTo("content://com.android.providers.downloads.documents/document/12")

        phone.setLockSoundUri("")
        assertThat(phone.settings.first().lockSoundUri).isEmpty()
    }

    @Test
    fun widgetBackgroundPreservesOldDefaultAndRoundTripsThroughBackup() = runTest {
        val source = newRepository()
        assertThat(source.settings.first().widgetTonalBackground).isFalse()
        source.setWidgetTonalBackground(true)
        val restored = newRepository()
        restored.importRaw(source.exportRaw())
        assertThat(restored.settings.first().widgetTonalBackground).isTrue()
        restored.importRaw(mapOf("widget_tonal_background" to "invalid"))
        assertThat(restored.settings.first().widgetTonalBackground).isFalse()
    }

    @Test
    fun `rolling back an import keeps settings written after it`() = runTest {
        val store = InMemoryDataStore()
        val repo = SettingsRepository(store)
        repo.setShowWeather(false)
        val before = repo.snapshot()
        repo.importRaw(mapOf("show_weather" to true, "home_columns" to 6))
        val imported = repo.snapshot()
        // e.g. the notification listener saving a held notification while the layout is written
        store.edit { it[stringPreferencesKey("people_held_notifications")] = "held" }

        repo.rollbackImport(before, imported)

        val s = repo.settings.first()
        assertThat(s.showWeather).isFalse()
        assertThat(store.data.first()[intPreferencesKey("home_columns")]).isNull()
        assertThat(store.data.first()[stringPreferencesKey("people_held_notifications")]).isEqualTo("held")
    }

    @Test
    fun networkPlaceNamesIsOptInAndRoundTripsThroughBackup() = runTest {
        val source = newRepository()
        assertThat(source.settings.first().networkPlaceNames).isFalse()
        source.setNetworkPlaceNames(true)
        val restored = newRepository()
        restored.importRaw(source.exportRaw())
        assertThat(restored.settings.first().networkPlaceNames).isTrue()
        restored.importRaw(mapOf("network_place_names" to "invalid"))
        assertThat(restored.settings.first().networkPlaceNames).isFalse()
    }

    @Test
    fun `searchContacts defaults to false and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().searchContacts).isFalse()

        repo.setSearchContacts(true)
        assertThat(repo.settings.first().searchContacts).isTrue()

        repo.setSearchContacts(false)
        assertThat(repo.settings.first().searchContacts).isFalse()
    }

    /** "Swipe down opens" is a second, separate set of pairings beside the swipe-up one. */
    @Test
    fun `swipeDownApps defaults to empty, round-trips, clears and stays apart from swipeUpApps`() = runTest {
        val repo = newRepository()
        assertThat(repo.swipeDownApps.first()).isEmpty()

        repo.setSwipeUpApp("a/a.M/0", "u/u.M/0")
        repo.setSwipeDownApp("a/a.M/0", "b/b.M/0")
        repo.setSwipeDownApp("c/c.M/0", "b/b.M/0")
        repo.setSwipeDownApp("c/c.M/0", null)
        assertThat(repo.swipeDownApps.first()).containsExactly("a/a.M/0", "b/b.M/0")
        assertThat(repo.swipeUpApps.first()).containsExactly("a/a.M/0", "u/u.M/0")

        val restored = newRepository()
        restored.importRaw(repo.exportRaw())
        assertThat(restored.swipeDownApps.first()).containsExactly("a/a.M/0", "b/b.M/0")
    }

    /** "Icon swipe distance": 100 % out of the box, kept within 100-400 %, and in the backup as a number. */
    @Test
    fun `iconSwipeDistance defaults to one, clamps and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().iconSwipeDistance).isEqualTo(1.0f)

        repo.setIconSwipeDistance(2.5f)
        assertThat(repo.settings.first().iconSwipeDistance).isEqualTo(2.5f)
        repo.setIconSwipeDistance(7.5f)
        assertThat(repo.settings.first().iconSwipeDistance).isEqualTo(7.5f)
        val imported = newRepository()
        imported.importRaw(repo.exportRaw())
        assertThat(imported.settings.first().iconSwipeDistance).isEqualTo(7.5f)
        repo.setIconSwipeDistance(12f)
        assertThat(repo.settings.first().iconSwipeDistance).isEqualTo(10f)
        repo.setIconSwipeDistance(0.2f)
        assertThat(repo.settings.first().iconSwipeDistance).isEqualTo(1.0f)

        repo.setIconSwipeDistance(3f)
        val restored = newRepository()
        restored.importRaw(mapOf("icon_swipe_distance" to 3))
        assertThat(restored.settings.first().iconSwipeDistance).isEqualTo(3.0f)
        assertThat(repo.exportRaw()).containsEntry("icon_swipe_distance", 3.0f)
    }

    /** The app a swipe up on an app's icon opens (app key -> app key): none out of the box, one per
     *  app, cleared with null, and in the backup like the other app-keyed settings. */
    @Test
    fun `swipeUpApps defaults to empty, round-trips and clears`() = runTest {
        val repo = newRepository()
        assertThat(repo.swipeUpApps.first()).isEmpty()

        repo.setSwipeUpApp("a/a.M/0", "b/b.M/0")
        repo.setSwipeUpApp("c/c.M/0", "b/b.M/0")
        assertThat(repo.swipeUpApps.first()).containsExactly("a/a.M/0", "b/b.M/0", "c/c.M/0", "b/b.M/0")

        repo.setSwipeUpApp("a/a.M/0", "d/d.M/0")
        repo.setSwipeUpApp("c/c.M/0", null)
        assertThat(repo.swipeUpApps.first()).containsExactly("a/a.M/0", "d/d.M/0")

        val restored = newRepository()
        restored.importRaw(repo.exportRaw())
        assertThat(restored.swipeUpApps.first()).containsExactly("a/a.M/0", "d/d.M/0")
    }

    @Test
    fun `leftSwipeAppKey defaults to blank and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().leftSwipeAppKey).isEmpty()

        repo.setLeftSwipeAppKey("com.example/Main/0")
        assertThat(repo.settings.first().leftSwipeAppKey).isEqualTo("com.example/Main/0")

        // null clears back to blank (None / gesture disabled).
        repo.setLeftSwipeAppKey(null)
        assertThat(repo.settings.first().leftSwipeAppKey).isEmpty()
    }

    @Test
    fun `weatherAppKey defaults to blank and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().weatherAppKey).isEmpty()

        repo.setWeatherAppKey(" com.weather/Main/0 ")
        assertThat(repo.settings.first().weatherAppKey).isEqualTo("com.weather/Main/0")

        // null clears back to blank: the weather line is plain text again.
        repo.setWeatherAppKey(null)
        assertThat(repo.settings.first().weatherAppKey).isEmpty()
    }

    @Test
    fun `desktopLocked defaults to false and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().desktopLocked).isFalse()

        repo.setDesktopLocked(true)
        assertThat(repo.settings.first().desktopLocked).isTrue()

        repo.setDesktopLocked(false)
        assertThat(repo.settings.first().desktopLocked).isFalse()
    }

    @Test
    fun `doubleTapToLock defaults to false and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().doubleTapToLock).isFalse()

        repo.setDoubleTapToLock(true)
        assertThat(repo.settings.first().doubleTapToLock).isTrue()

        repo.setDoubleTapToLock(false)
        assertThat(repo.settings.first().doubleTapToLock).isFalse()
    }

    @Test
    fun `showFrequentApps defaults to false and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().showFrequentApps).isFalse()

        repo.setShowFrequentApps(true)
        assertThat(repo.settings.first().showFrequentApps).isTrue()

        repo.setShowFrequentApps(false)
        assertThat(repo.settings.first().showFrequentApps).isFalse()
    }

    @Test
    fun `app usage is excluded from export`() = runTest {
        val store = InMemoryDataStore()
        val settings = SettingsRepository(store)
        val usage = AppUsageRepository(store)
        // Volatile per-launch frecency data is device-local and must not enter a backup.
        usage.recordLaunch("com.example/Main/0")

        assertThat(settings.exportRaw().keys).doesNotContain(AppUsageRepository.USAGE_KEY)
    }

    @Test
    fun `app usage survives a restore that omits it`() = runTest {
        val store = InMemoryDataStore()
        val settings = SettingsRepository(store)
        val usage = AppUsageRepository(store)
        usage.recordLaunch("com.example/Main/0")

        // Restoring a backup that no longer carries app_usage must not wipe this device's stats.
        settings.importRaw(mapOf("home_columns" to 5))

        assertThat(usage.usage.first()).containsKey("com.example/Main/0")
        assertThat(settings.settings.first().homeColumns).isEqualTo(5)
    }

    /** Issue #33: the count of apps opened elsewhere keeps things of this phone's own beside the scores: the
     *  moment Android's record was read up to, the app that was in front then, which switching-on the count
     *  is of, and the launcher's own launches since. A backup holds none of them, and a restore that leaves
     *  the switch on keeps them all: it is the same count going on. */
    @Test
    fun `the bookkeeping of counting apps opened elsewhere stays on this phone across a restore`() = runTest {
        val store = InMemoryDataStore()
        val settings = SettingsRepository(store)
        val usage = AppUsageRepository(store)
        settings.setCountSystemUsage(true, now = 1_000L)
        usage.recordOpenings(usage.systemCount.first()!!, emptyList(), syncedTo = 1_500L, inFront = "com.example")
        usage.recordLaunch("com.example/Main/0", at = 2_000L)
        val count = usage.systemCount.first()
        assertThat(count).isEqualTo(SystemCount(period = 1, syncedTo = 1_500L, inFront = "com.example"))

        val backup = settings.exportRaw()
        assertThat(backup.keys).containsNoneOf(
            AppUsageRepository.SYSTEM_SYNC_KEY, AppUsageRepository.OWN_LAUNCHES_KEY,
            AppUsageRepository.SYSTEM_FRONT_KEY, AppUsageRepository.COUNTING_PERIOD_KEY,
            AppUsageRepository.COUNTING_SINCE_KEY,
        )
        assertThat(backup["count_system_usage"]).isEqualTo(true)

        settings.importRaw(backup)

        assertThat(usage.systemCount.first()).isEqualTo(count)
        assertThat(usage.ownLaunches.first()).containsExactly("com.example/Main/0" to 2_000L)
        // And the moment the count began: a launch asked before it is still not of this count.
        usage.recordLaunch("com.example/Main/0", at = 500L)
        assertThat(usage.ownLaunches.first()).containsExactly("com.example/Main/0" to 2_000L)
    }

    /** A restore that turns the switch on is the switch turned on: the count starts at that moment, whatever
     *  the file says of another phone's reading. One that turns it off forgets the bookkeeping. */
    @Test
    fun `a restore that switches the count of apps opened elsewhere on starts it from that moment`() = runTest {
        val store = InMemoryDataStore()
        val settings = SettingsRepository(store)
        val usage = AppUsageRepository(store)
        usage.recordLaunch("com.example/Main/0", at = 2_000L)
        val before = System.currentTimeMillis()

        settings.importRaw(
            mapOf(
                "count_system_usage" to true,
                AppUsageRepository.SYSTEM_SYNC_KEY to 5,
                AppUsageRepository.OWN_LAUNCHES_KEY to "com.other/Main/0\t7",
                AppUsageRepository.SYSTEM_FRONT_KEY to "com.other",
                AppUsageRepository.COUNTING_PERIOD_KEY to 99,
                AppUsageRepository.COUNTING_SINCE_KEY to 5,
            ),
        )

        assertThat(settings.settings.first().countSystemUsage).isTrue()
        assertThat(usage.systemSyncedTo.first()).isAtLeast(before)
        assertThat(usage.ownLaunches.first()).isEmpty()
        // The first switching-on of this phone's count, with no app known to be in front: nothing of the file's.
        assertThat(usage.systemCount.first()?.period).isEqualTo(1L)
        assertThat(usage.systemCount.first()?.inFront).isNull()

        // Nor the file's word of when the count began: a launch asked before the restore is not of this count.
        usage.recordLaunch("com.example/Main/0", at = 3_000L)
        assertThat(usage.ownLaunches.first()).isEmpty()
        usage.recordLaunch("com.example/Main/0", at = System.currentTimeMillis())
        assertThat(usage.ownLaunches.first()).hasSize(1)
        settings.importRaw(mapOf("home_columns" to 5))

        assertThat(settings.settings.first().countSystemUsage).isFalse()
        assertThat(usage.systemSyncedTo.first()).isEqualTo(0L)
        assertThat(usage.ownLaunches.first()).isEmpty()

        // Switched on once more, it is the third change of the switch: the number went on through the
        // restore that switched it off, so a read made for the first count is not taken for this one.
        settings.setCountSystemUsage(true, now = 9_000L)
        assertThat(usage.systemCount.first()).isEqualTo(SystemCount(period = 3, syncedTo = 9_000L, inFront = null))
    }

    @Test
    fun `importRaw preserves device-local state and applies restored values`() = runTest {
        val repo = newRepository()
        repo.setLocalLastBackup(HomeProfile.FIRST_ID, 123L)

        repo.importRaw(mapOf("home_columns" to 5))

        // The device's own last-export timestamp survives the restore; the value applies.
        assertThat(repo.localLastBackupTime.first()).isEqualTo(123L)
        assertThat(repo.settings.first().homeColumns).isEqualTo(5)
    }

    @Test
    fun `held notifications survive restoring a backup and recreating the repository`() = runTest {
        val store = InMemoryDataStore()
        val repo = SettingsRepository(store)
        val held = mapOf(
            "0|example.mail|42|message|10001" to 1_790_752_800_000L,
            "0|example.chat|7|conversation|10002" to 1_790_770_800_000L,
        )
        repo.setHeldNotifications(held)
        repo.setHomeColumns(5)
        val backup = repo.exportRaw()
        assertThat(backup).doesNotContainKey("people_held_notifications")

        repo.setHomeColumns(4)
        repo.importRaw(backup)

        // A new listener must be able to identify its snoozes from the persisted state after restore.
        val reopened = SettingsRepository(store)
        assertThat(reopened.heldNotifications.first()).containsExactlyEntriesIn(held)
        assertThat(reopened.settings.first().homeColumns).isEqualTo(5)
    }

    @Test
    fun `restoring foreign held notifications preserves this devices own registry`() = runTest {
        val store = InMemoryDataStore()
        val repo = SettingsRepository(store)
        val held = mapOf("local-notification" to 1_790_752_800_000L)
        repo.setHeldNotifications(held)

        repo.importRaw(
            mapOf(
                "people_held_notifications" to "foreign-notification\t1790770800000",
                "home_columns" to 5,
            ),
        )

        val reopened = SettingsRepository(store)
        assertThat(reopened.heldNotifications.first()).containsExactlyEntriesIn(held)
        assertThat(reopened.settings.first().homeColumns).isEqualTo(5)
    }

    @Test
    fun `restoring a foreign registry never creates held notifications on this device`() = runTest {
        val repo = newRepository()

        repo.importRaw(mapOf("people_held_notifications" to "foreign-notification\t1790770800000"))

        assertThat(repo.heldNotifications.first()).isEmpty()
        assertThat(repo.exportRaw()).doesNotContainKey("people_held_notifications")
    }

    @Test
    fun `importRaw tolerates a legacy Drive-era backup without importing its keys`() = runTest {
        val repo = newRepository()
        // A ≤0.7.11 backup may contain Drive/updater bookkeeping (both features were removed in
        // 0.7.12); the names must be dropped silently and the rest of the restore must apply.
        repo.importRaw(
            mapOf(
                "drive_backup_enabled" to true,
                "auto_update_enabled" to false,
                "update_last_notified_version" to "0.7.11",
                "home_columns" to 5,
            ),
        )

        assertThat(repo.settings.first().homeColumns).isEqualTo(5)
        assertThat(repo.exportRaw().keys).containsNoneOf("drive_backup_enabled", "auto_update_enabled")
    }

    @Test
    fun `homeRows defaults to 6, persists and coerces to its range`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().homeRows).isEqualTo(6)

        repo.setHomeRows(7)
        assertThat(repo.settings.first().homeRows).isEqualTo(7)

        // Ten rows pack a seven-column grid on a tall display (Telegram ask, 2026-10-29).
        repo.setHomeRows(10)
        assertThat(repo.settings.first().homeRows).isEqualTo(10)

        repo.setHomeRows(99)
        assertThat(repo.settings.first().homeRows).isEqualTo(SettingsRepository.MAX_ROWS)

        repo.setHomeRows(1)
        assertThat(repo.settings.first().homeRows).isEqualTo(SettingsRepository.MIN_ROWS)
    }

    @Test
    fun `notificationWidgetCountStyle defaults to number and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().notificationWidgetCountStyle)
            .isEqualTo(LauncherSettings.COUNT_NUMBER)

        repo.setNotificationWidgetCountStyle(LauncherSettings.COUNT_DOT)
        assertThat(repo.settings.first().notificationWidgetCountStyle)
            .isEqualTo(LauncherSettings.COUNT_DOT)
    }

    @Test
    fun `notificationWidgetCountStyle falls back to number on an unknown stored value`() = runTest {
        val repo = newRepository()
        repo.setNotificationWidgetCountStyle("garbage")
        assertThat(repo.settings.first().notificationWidgetCountStyle)
            .isEqualTo(LauncherSettings.COUNT_NUMBER)
    }

    @Test
    fun `homePageMarker defaults to ring and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().homePageMarker).isEqualTo(LauncherSettings.MARKER_RING)

        repo.setHomePageMarker(LauncherSettings.MARKER_HOUSE)
        assertThat(repo.settings.first().homePageMarker).isEqualTo(LauncherSettings.MARKER_HOUSE)
    }

    @Test
    fun `pageSwitchSpeed defaults to normal and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().pageSwitchSpeed).isEqualTo(LauncherSettings.SPEED_NORMAL)

        repo.setPageSwitchSpeed(LauncherSettings.SPEED_FASTEST)
        assertThat(repo.settings.first().pageSwitchSpeed).isEqualTo(LauncherSettings.SPEED_FASTEST)
    }

    @Test
    fun `pageSwitchSpeed falls back to normal on an unknown stored value`() = runTest {
        val repo = newRepository()
        repo.setPageSwitchSpeed("garbage")
        assertThat(repo.settings.first().pageSwitchSpeed).isEqualTo(LauncherSettings.SPEED_NORMAL)
    }

    @Test
    fun `pageSwitchSpeed is exported and imported as a string preference`() = runTest {
        val repo = newRepository()
        repo.setPageSwitchSpeed(LauncherSettings.SPEED_FAST)
        assertThat(repo.exportRaw()["page_switch_speed"]).isEqualTo(LauncherSettings.SPEED_FAST)

        val other = newRepository()
        other.importRaw(mapOf("page_switch_speed" to LauncherSettings.SPEED_FAST))
        assertThat(other.settings.first().pageSwitchSpeed).isEqualTo(LauncherSettings.SPEED_FAST)
    }

    @Test
    fun `homePageMarker falls back to ring on an unknown stored value`() = runTest {
        val repo = newRepository()
        repo.setHomePageMarker("garbage")
        assertThat(repo.settings.first().homePageMarker).isEqualTo(LauncherSettings.MARKER_RING)
    }

    @Test
    fun `homePageMarker is exported and imported as a string preference`() = runTest {
        val repo = newRepository()
        repo.setHomePageMarker(LauncherSettings.MARKER_HOUSE)
        assertThat(repo.exportRaw()["home_page_marker"]).isEqualTo(LauncherSettings.MARKER_HOUSE)

        val other = newRepository()
        other.importRaw(mapOf("home_page_marker" to LauncherSettings.MARKER_HOUSE))
        assertThat(other.settings.first().homePageMarker).isEqualTo(LauncherSettings.MARKER_HOUSE)
    }

    @Test
    fun `importRaw ignores a wrong-typed value for a known key`() = runTest {
        val repo = newRepository()
        repo.importRaw(
            mapOf(
                "home_columns" to true,        // boolean for an int key -> must be dropped
                "show_weather" to 7,           // number for a boolean key -> must be dropped
                "drawer_columns" to 6,         // correct type -> applied
            ),
        )
        val s = repo.settings.first()          // must not throw ClassCastException
        assertThat(s.homeColumns).isEqualTo(4) // default
        assertThat(s.showWeather).isTrue()     // default
        assertThat(s.drawerColumns).isEqualTo(6)
    }

    @Test
    fun `importRaw never imports device-local bookkeeping keys`() = runTest {
        val repo = newRepository()
        repo.importRaw(mapOf("drive_backup_enabled" to "not-a-boolean", "app_usage" to 12345))
        // Settings stay readable (no wrong-typed value landed) and the name never re-exports.
        assertThat(repo.settings.first().homeColumns).isEqualTo(4) // default, no crash
        assertThat(repo.exportRaw().keys).doesNotContain("drive_backup_enabled")
    }

    @Test
    fun `drawer folder names with tabs and newlines round-trip without corrupting the record`() = runTest {
        val repo = newRepository()
        val id = repo.createDrawerFolder("Fun\tstuff\nrow2")
        repo.addAppsToDrawerFolder(id, listOf("com.a/A/0", "com.b/B/0"))
        val folder = repo.drawerFolders.first().single()
        assertThat(folder.name).isEqualTo("Fun stuff row2")
        assertThat(folder.appKeys).containsExactly("com.a/A/0", "com.b/B/0").inOrder()
    }

    /** Issue #32: the apps inside a drawer folder can be put in the order of their names, as a home folder's.
     *  The caller hands the order (the app list's, A to Z); an app it does not name stays after the named ones,
     *  in the order it had; the other folders are not touched. */
    @Test
    fun `a drawer folder's apps are put in the order given, the unnamed after them`() = runTest {
        val repo = newRepository()
        val tools = repo.createDrawerFolder("Tools")
        val games = repo.createDrawerFolder("Games")
        repo.addAppsToDrawerFolder(tools, listOf("com.notes/N/0", "com.gone/G/0", "com.mail/M/0", "com.old/O/0", "com.docs/D/0"))
        repo.addAppsToDrawerFolder(games, listOf("com.zebra/Z/0", "com.ant/A/0"))

        repo.sortDrawerFolder(tools, listOf("com.ant/A/0", "com.docs/D/0", "com.mail/M/0", "com.notes/N/0", "com.zebra/Z/0"))

        val folders = repo.drawerFolders.first().associateBy { it.id }
        assertThat(folders.getValue(tools).appKeys)
            .containsExactly("com.docs/D/0", "com.mail/M/0", "com.notes/N/0", "com.gone/G/0", "com.old/O/0").inOrder()
        assertThat(folders.getValue(games).appKeys).containsExactly("com.zebra/Z/0", "com.ant/A/0").inOrder()
        // A folder that is not there: nothing happens.
        repo.sortDrawerFolder(99, listOf("com.ant/A/0"))
        assertThat(repo.drawerFolders.first()).hasSize(2)
    }

    /** Discussion #34: finding hidden apps in the search is asked for, never on by itself; it is a setting like
     *  any other, so a backup carries it. */
    @Test
    fun `searchHiddenApps defaults to false, round-trips and restores from a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().searchHiddenApps).isFalse()

        repo.setSearchHiddenApps(true)
        assertThat(repo.settings.first().searchHiddenApps).isTrue()

        val restored = newRepository()
        restored.importRaw(repo.exportRaw())
        assertThat(restored.settings.first().searchHiddenApps).isTrue()

        repo.setSearchHiddenApps(false)
        assertThat(repo.settings.first().searchHiddenApps).isFalse()
    }

    @Test
    fun `twoLineHomeLabels defaults to false and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().twoLineHomeLabels).isFalse()

        repo.setTwoLineHomeLabels(true)
        assertThat(repo.settings.first().twoLineHomeLabels).isTrue()

        repo.setTwoLineHomeLabels(false)
        assertThat(repo.settings.first().twoLineHomeLabels).isFalse()
    }

    @Test
    fun `sortDrawerFolders defaults to false, round-trips and restores from a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().sortDrawerFolders).isFalse()

        repo.setSortDrawerFolders(true)
        assertThat(repo.settings.first().sortDrawerFolders).isTrue()
        assertThat(repo.exportRaw()["sort_drawer_folders"]).isEqualTo(true)

        val restored = newRepository()
        restored.importRaw(mapOf("sort_drawer_folders" to true))
        assertThat(restored.settings.first().sortDrawerFolders).isTrue()
    }

    @Test
    fun `mixDrawerFolders defaults to false, round-trips and restores from a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().mixDrawerFolders).isFalse()

        repo.setMixDrawerFolders(true)
        assertThat(repo.settings.first().mixDrawerFolders).isTrue()
        assertThat(repo.exportRaw()["mix_drawer_folders"]).isEqualTo(true)

        val restored = newRepository()
        restored.importRaw(mapOf("mix_drawer_folders" to true))
        assertThat(restored.settings.first().mixDrawerFolders).isTrue()
    }

    @Test
    fun `folderColumns defaults to 4, clamps to 3 to 6, round-trips and restores from a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().folderColumns).isEqualTo(4)

        repo.setFolderColumns(9)
        assertThat(repo.settings.first().folderColumns).isEqualTo(6)
        repo.setFolderColumns(1)
        assertThat(repo.settings.first().folderColumns).isEqualTo(3)
        repo.setFolderColumns(5)
        assertThat(repo.exportRaw()["folder_columns"]).isEqualTo(5)

        val restored = newRepository()
        restored.importRaw(mapOf("folder_columns" to 5))
        assertThat(restored.settings.first().folderColumns).isEqualTo(5)
    }

    /** Issue #24: room under the dock so the thumb reaches it, 0 dp out of the box, up to 48 dp. */
    @Test
    fun `dockBottomSpacing defaults to 0, clamps to 0 to 48, round-trips and restores from a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().dockBottomSpacing).isEqualTo(0)

        repo.setDockBottomSpacing(100)
        assertThat(repo.settings.first().dockBottomSpacing).isEqualTo(LauncherSettings.MAX_DOCK_BOTTOM_SPACING)
        repo.setDockBottomSpacing(-4)
        assertThat(repo.settings.first().dockBottomSpacing).isEqualTo(0)
        repo.setDockBottomSpacing(24)
        assertThat(repo.exportRaw()["dock_bottom_spacing"]).isEqualTo(24)

        val restored = newRepository()
        restored.importRaw(mapOf("dock_bottom_spacing" to 24))
        assertThat(restored.settings.first().dockBottomSpacing).isEqualTo(24)
    }

    @Test
    fun `collapsed settings sections start empty, toggle per section and restore from a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().collapsedSettingsSections).isEmpty()

        repo.setSettingsSectionCollapsed("dock", true)
        repo.setSettingsSectionCollapsed("icons", true)
        assertThat(repo.settings.first().collapsedSettingsSections).containsExactly("dock", "icons")
        repo.setSettingsSectionCollapsed("dock", false)
        assertThat(repo.settings.first().collapsedSettingsSections).containsExactly("icons")
        assertThat(repo.exportRaw()["collapsed_settings_sections"]).isEqualTo("icons")

        val restored = newRepository()
        restored.importRaw(mapOf("collapsed_settings_sections" to "home,drawer"))
        assertThat(restored.settings.first().collapsedSettingsSections).containsExactly("home", "drawer")
    }

    @Test
    fun `blurBehindDrawer defaults to false, round-trips and restores from a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().blurBehindDrawer).isFalse()

        repo.setBlurBehindDrawer(true)
        assertThat(repo.settings.first().blurBehindDrawer).isTrue()
        assertThat(repo.exportRaw()["blur_behind_drawer"]).isEqualTo(true)

        val restored = newRepository()
        restored.importRaw(mapOf("blur_behind_drawer" to true))
        assertThat(restored.settings.first().blurBehindDrawer).isTrue()
    }

    @Test
    fun `themeAllIcons defaults to false, round-trips and restores from a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().themeAllIcons).isFalse()

        repo.setThemeAllIcons(true)
        assertThat(repo.settings.first().themeAllIcons).isTrue()
        assertThat(repo.exportRaw()["theme_all_icons"]).isEqualTo(true)

        val restored = newRepository()
        restored.importRaw(mapOf("theme_all_icons" to true))
        assertThat(restored.settings.first().themeAllIcons).isTrue()
    }

    /** Issue #17: folder names show by default; each surface's switch round-trips and restores. */
    @Test
    fun `folder names show by default, each surface's switch round-trips and restores from a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().showHomeFolderNames).isTrue()
        assertThat(repo.settings.first().showDrawerFolderNames).isTrue()

        repo.setShowHomeFolderNames(false)
        assertThat(repo.settings.first().showHomeFolderNames).isFalse()
        assertThat(repo.settings.first().showDrawerFolderNames).isTrue()
        repo.setShowDrawerFolderNames(false)
        assertThat(repo.settings.first().showDrawerFolderNames).isFalse()
        assertThat(repo.exportRaw()["show_home_folder_names"]).isEqualTo(false)
        assertThat(repo.exportRaw()["show_drawer_folder_names"]).isEqualTo(false)

        val restored = newRepository()
        restored.importRaw(mapOf("show_home_folder_names" to false, "show_drawer_folder_names" to false))
        assertThat(restored.settings.first().showHomeFolderNames).isFalse()
        assertThat(restored.settings.first().showDrawerFolderNames).isFalse()
    }

    @Test
    fun `moveDrawerFolder swaps a folder with its neighbour and stops at the ends`() = runTest {
        val repo = newRepository()
        val a = repo.createDrawerFolder("A")
        val b = repo.createDrawerFolder("B")
        val c = repo.createDrawerFolder("C")
        suspend fun order() = repo.drawerFolders.first().map { it.id }

        repo.moveDrawerFolder(c, by = -1)
        assertThat(order()).containsExactly(a, c, b).inOrder()

        repo.moveDrawerFolder(a, by = -1) // already first
        repo.moveDrawerFolder(b, by = 1) // already last
        repo.moveDrawerFolder(99L, by = 1) // no such folder
        assertThat(order()).containsExactly(a, c, b).inOrder()

        repo.moveDrawerFolder(a, by = 1)
        assertThat(order()).containsExactly(c, a, b).inOrder()
    }

    @Test
    fun `twoLineDrawerLabels defaults to true and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().twoLineDrawerLabels).isTrue()

        repo.setTwoLineDrawerLabels(false)
        assertThat(repo.settings.first().twoLineDrawerLabels).isFalse()

        repo.setTwoLineDrawerLabels(true)
        assertThat(repo.settings.first().twoLineDrawerLabels).isTrue()
    }

    @Test
    fun `the two-line label switches survive a backup round-trip and reject a wrong type`() = runTest {
        val repo = newRepository()
        repo.setTwoLineHomeLabels(true)
        repo.setTwoLineDrawerLabels(false)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("two_line_home_labels", true)
        assertThat(exported).containsEntry("two_line_drawer_labels", false)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().twoLineHomeLabels).isTrue()
        assertThat(restored.settings.first().twoLineDrawerLabels).isFalse()

        // Registered as boolean keys: a wrong-typed value is dropped instead of poisoning the store.
        restored.importRaw(mapOf("two_line_home_labels" to "yes", "two_line_drawer_labels" to 1))
        val s = restored.settings.first() // must not throw ClassCastException
        assertThat(s.twoLineHomeLabels).isFalse()
        assertThat(s.twoLineDrawerLabels).isTrue()
    }

    @Test
    fun `the default-launcher reminder shows until it is dismissed, then stays dismissed`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().defaultReminderDismissed).isFalse()

        repo.dismissDefaultReminder()
        assertThat(repo.settings.first().defaultReminderDismissed).isTrue()
    }

    @Test
    fun `a dismissed reminder belongs to this device - never exported, kept through a restore`() = runTest {
        val repo = newRepository()
        repo.dismissDefaultReminder()
        assertThat(repo.exportRaw()).doesNotContainKey("default_reminder_dismissed")

        repo.importRaw(mapOf("home_columns" to 5))
        assertThat(repo.settings.first().defaultReminderDismissed).isTrue()

        // A backup from a device where it was dismissed must not dismiss it here.
        val fresh = newRepository()
        fresh.importRaw(mapOf("default_reminder_dismissed" to true))
        assertThat(fresh.settings.first().defaultReminderDismissed).isFalse()
    }

    @Test
    fun `infiniteScroll defaults to on and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().infiniteScroll).isTrue()

        repo.setInfiniteScroll(false)
        assertThat(repo.settings.first().infiniteScroll).isFalse()

        repo.setInfiniteScroll(true)
        assertThat(repo.settings.first().infiniteScroll).isTrue()
    }

    @Test
    fun `infiniteScroll survives a backup round-trip and rejects a wrong type`() = runTest {
        val repo = newRepository()
        repo.setInfiniteScroll(false)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("infinite_scroll", false)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().infiniteScroll).isFalse()

        restored.importRaw(mapOf("infinite_scroll" to "no"))
        assertThat(restored.settings.first().infiniteScroll).isTrue() // must not throw ClassCastException
    }

    @Test
    fun `wallpaperScroll defaults to on and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().wallpaperScroll).isTrue()

        repo.setWallpaperScroll(false)
        assertThat(repo.settings.first().wallpaperScroll).isFalse()

        repo.setWallpaperScroll(true)
        assertThat(repo.settings.first().wallpaperScroll).isTrue()
    }

    @Test
    fun `hidePrivateSpaceWhenLocked defaults to off and round-trips`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().hidePrivateSpaceWhenLocked).isFalse()

        repo.setHidePrivateSpaceWhenLocked(true)
        assertThat(repo.settings.first().hidePrivateSpaceWhenLocked).isTrue()

        repo.setHidePrivateSpaceWhenLocked(false)
        assertThat(repo.settings.first().hidePrivateSpaceWhenLocked).isFalse()
    }

    @Test
    fun `hidePrivateSpaceWhenLocked survives a backup round-trip and rejects a wrong type`() = runTest {
        val repo = newRepository()
        repo.setHidePrivateSpaceWhenLocked(true)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("hide_private_space_locked", true)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().hidePrivateSpaceWhenLocked).isTrue()

        restored.importRaw(mapOf("hide_private_space_locked" to "yes"))
        assertThat(restored.settings.first().hidePrivateSpaceWhenLocked).isFalse() // must not throw ClassCastException
    }

    @Test
    fun `wallpaperScroll survives a backup round-trip and rejects a wrong type`() = runTest {
        val repo = newRepository()
        repo.setWallpaperScroll(false)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("wallpaper_scroll", false)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().wallpaperScroll).isFalse()

        restored.importRaw(mapOf("wallpaper_scroll" to "no"))
        assertThat(restored.settings.first().wallpaperScroll).isTrue() // must not throw ClassCastException
    }

    @Test
    fun `icon scale clamps on write and read, survives a backup round-trip and rejects a wrong type`() = runTest {
        val repo = newRepository()
        repo.setIconScale(2f)
        assertThat(repo.settings.first().iconScale).isEqualTo(1.3f)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("icon_scale", 1.3f)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().iconScale).isEqualTo(1.3f)
        restored.importRaw(mapOf("icon_scale" to 0.1))
        assertThat(restored.settings.first().iconScale).isEqualTo(0.8f) // out of range: clamped on read
        restored.importRaw(mapOf("icon_scale" to "big"))
        // Wrong type: dropped (a restore starts from a cleared store, so the default is back) and no
        // ClassCastException on the read.
        assertThat(restored.settings.first().iconScale).isEqualTo(1.0f)
    }

    /** A Telegram request after 0.9.7: widget edges aligned with icons is opt-in and travels in a backup. */
    @Test
    fun `widget edges align with icons is off by default and survives a backup round-trip`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().widgetEdgesAlignWithIcons).isFalse()
        repo.setWidgetEdgesAlignWithIcons(true)
        assertThat(repo.settings.first().widgetEdgesAlignWithIcons).isTrue()
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("widget_inset_like_icons", true)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().widgetEdgesAlignWithIcons).isTrue()
    }

    /** A Telegram request after 0.9.7: hiding home-screen apps from the drawer is opt-in and travels in a backup. */
    @Test
    fun `hide home apps from drawer is off by default and survives a backup round-trip`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().hideHomeAppsFromDrawer).isFalse()
        repo.setHideHomeAppsFromDrawer(true)
        assertThat(repo.settings.first().hideHomeAppsFromDrawer).isTrue()
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("hide_home_apps_from_drawer", true)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().hideHomeAppsFromDrawer).isTrue()
        restored.importRaw(mapOf("hide_home_apps_from_drawer" to 1))
        assertThat(restored.settings.first().hideHomeAppsFromDrawer).isFalse() // wrong type dropped
    }

    /** Issue #17 item 3: the Nova-style folder swipe is opt-in, off out of the box, and travels in a backup. */
    @Test
    fun `folder swipe opens first app is off by default and survives a backup round-trip`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().folderSwipeOpensFirstApp).isFalse()
        repo.setFolderSwipeOpensFirstApp(true)
        assertThat(repo.settings.first().folderSwipeOpensFirstApp).isTrue()
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("folder_swipe_first_app", true)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().folderSwipeOpensFirstApp).isTrue()
        restored.importRaw(mapOf("folder_swipe_first_app" to "yes"))
        assertThat(restored.settings.first().folderSwipeOpensFirstApp).isFalse() // wrong type dropped, no ClassCastException
    }

    /** A Telegram request after 0.9.7: the drawer's icons sized apart from home's. Until the drawer's own
     *  value is set it follows the home scale, so an update changes nobody's look. */
    @Test
    fun `drawer icon scale follows the home scale until set, then clamps and survives a backup round-trip`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().drawerIconScale).isEqualTo(1.0f)
        repo.setIconScale(1.2f)
        assertThat(repo.settings.first().drawerIconScale).isEqualTo(1.2f)

        repo.setDrawerIconScale(0.5f)
        assertThat(repo.settings.first().drawerIconScale).isEqualTo(0.8f) // clamped on write
        assertThat(repo.settings.first().iconScale).isEqualTo(1.2f) // home untouched
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("drawer_icon_scale", 0.8f)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().drawerIconScale).isEqualTo(0.8f)
        restored.importRaw(mapOf("icon_scale" to 1.1, "drawer_icon_scale" to 9))
        assertThat(restored.settings.first().drawerIconScale).isEqualTo(1.3f) // out of range: clamped on read
        restored.importRaw(mapOf("icon_scale" to 1.1, "drawer_icon_scale" to "big"))
        assertThat(restored.settings.first().drawerIconScale).isEqualTo(1.1f) // wrong type dropped: follows home again
    }

    @Test
    fun `drawer blur strength clamps on write and read, survives a backup round-trip and rejects a wrong type`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().drawerBlurStrength).isEqualTo(1.0f)
        repo.setDrawerBlurStrength(5f)
        assertThat(repo.settings.first().drawerBlurStrength).isEqualTo(2.0f) // clamped on write
        repo.setDrawerBlurStrength(0.5f)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("drawer_blur_strength", 0.5f)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().drawerBlurStrength).isEqualTo(0.5f)
        restored.importRaw(mapOf("drawer_blur_strength" to 0.01))
        assertThat(restored.settings.first().drawerBlurStrength).isEqualTo(0.1f) // out of range: clamped on read
        restored.importRaw(mapOf("drawer_blur_strength" to "strong"))
        assertThat(restored.settings.first().drawerBlurStrength).isEqualTo(1.0f) // wrong type dropped: the default
    }

    @Test
    fun `the charging animation is on until switched off, and the choice travels in a backup`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().chargingAnimation).isTrue()
        repo.setChargingAnimation(false)
        assertThat(repo.settings.first().chargingAnimation).isFalse()
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("charging_animation", false)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().chargingAnimation).isFalse()
        restored.importRaw(mapOf("charging_animation" to "no"))
        assertThat(restored.settings.first().chargingAnimation).isTrue() // wrong type dropped: the default
    }

    @Test
    fun `icon shape is the system's until picked, survives a backup round-trip and reads an unknown id as the system's`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().iconShape).isEqualTo(org.arkikeskus.launcher.model.IconShape.SYSTEM)
        repo.setIconShape(org.arkikeskus.launcher.model.IconShape.HEXAGON)
        assertThat(repo.settings.first().iconShape).isEqualTo(org.arkikeskus.launcher.model.IconShape.HEXAGON)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("icon_shape", "hexagon")

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().iconShape).isEqualTo(org.arkikeskus.launcher.model.IconShape.HEXAGON)
        restored.importRaw(mapOf("icon_shape" to "star"))
        assertThat(restored.settings.first().iconShape).isEqualTo(org.arkikeskus.launcher.model.IconShape.SYSTEM) // unknown: the system's
        restored.importRaw(mapOf("icon_shape" to 7))
        assertThat(restored.settings.first().iconShape).isEqualTo(org.arkikeskus.launcher.model.IconShape.SYSTEM) // wrong type dropped
    }

    @Test
    fun `font family is the default until set, survives a backup round-trip and reads an unknown key as the default`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().fontFamily).isEqualTo(LauncherSettings.FONT_DEFAULT)
        repo.setFontFamily(LauncherSettings.FONT_SERIF)
        assertThat(repo.settings.first().fontFamily).isEqualTo(LauncherSettings.FONT_SERIF)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("font_family", LauncherSettings.FONT_SERIF)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().fontFamily).isEqualTo(LauncherSettings.FONT_SERIF)
        restored.importRaw(mapOf("font_family" to "comic"))
        assertThat(restored.settings.first().fontFamily).isEqualTo(LauncherSettings.FONT_DEFAULT) // unknown: the default
        restored.importRaw(mapOf("font_family" to 7))
        assertThat(restored.settings.first().fontFamily).isEqualTo(LauncherSettings.FONT_DEFAULT) // wrong type dropped
    }

    @Test
    fun `drawer background colour is the theme until set, survives a backup round-trip and clears back to the theme`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().drawerBackgroundColor).isNull()
        repo.setDrawerBackgroundColor(0xFF42A5F5.toInt())
        assertThat(repo.settings.first().drawerBackgroundColor).isEqualTo(0xFF42A5F5.toInt())
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("drawer_background_color", 0xFF42A5F5.toInt())

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().drawerBackgroundColor).isEqualTo(0xFF42A5F5.toInt())
        // JSON hands an ARGB colour back as the unsigned Long: it wraps to the same Int.
        restored.importRaw(mapOf("drawer_background_color" to 0xFFFFFFFFL))
        assertThat(restored.settings.first().drawerBackgroundColor).isEqualTo(0xFFFFFFFF.toInt())
        restored.importRaw(mapOf("drawer_background_color" to "blue"))
        assertThat(restored.settings.first().drawerBackgroundColor).isNull() // wrong type dropped: the theme

        repo.setDrawerBackgroundColor(null)
        assertThat(repo.settings.first().drawerBackgroundColor).isNull()
        assertThat(repo.exportRaw()).doesNotContainKey("drawer_background_color")
    }

    /** The owner's 1.0.1 ask: the drawer's label colour, chosen like home's. Automatic (black or white by what the
     *  drawer looks like) until set, kept through a backup round-trip, and automatic again once cleared. */
    @Test
    fun `drawer label colour is automatic until set, survives a backup round-trip and clears back to automatic`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().drawerLabelColor).isNull()
        repo.setDrawerLabelColor(0xFF42A5F5.toInt())
        assertThat(repo.settings.first().drawerLabelColor).isEqualTo(0xFF42A5F5.toInt())
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("drawer_label_color", 0xFF42A5F5.toInt())

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().drawerLabelColor).isEqualTo(0xFF42A5F5.toInt())
        // JSON hands an ARGB colour back as the unsigned Long: it wraps to the same Int.
        restored.importRaw(mapOf("drawer_label_color" to 0xFFFFFFFFL))
        assertThat(restored.settings.first().drawerLabelColor).isEqualTo(0xFFFFFFFF.toInt())
        restored.importRaw(mapOf("drawer_label_color" to "blue"))
        assertThat(restored.settings.first().drawerLabelColor).isNull() // wrong type dropped: automatic

        repo.setDrawerLabelColor(null)
        assertThat(repo.settings.first().drawerLabelColor).isNull()
        assertThat(repo.exportRaw()).doesNotContainKey("drawer_label_color")
    }

    /** The owner's 1.0.0 note: "Transparent" is a choice of its own in the colour setting (no colour layer at all), stored
     *  as a value, not cleared like the theme, so it survives a backup round-trip. */
    @Test
    fun `the transparent drawer colour is stored as a choice of its own, not the theme`() = runTest {
        val repo = newRepository()
        repo.setDrawerBackgroundColor(LauncherSettings.DRAWER_COLOR_TRANSPARENT)
        assertThat(repo.settings.first().drawerBackgroundColor).isEqualTo(LauncherSettings.DRAWER_COLOR_TRANSPARENT)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("drawer_background_color", LauncherSettings.DRAWER_COLOR_TRANSPARENT)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().drawerBackgroundColor).isEqualTo(LauncherSettings.DRAWER_COLOR_TRANSPARENT)
    }

    /** The dim over the user's own picture behind the drawer (the owner's 1.0.0 note): off until set, clamped to
     *  0-1, in backups as a Float like the other sliders, a wrong type dropped. */
    @Test
    fun `drawer picture dim is off until set, clamps on write and read, and survives a backup round-trip`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().drawerPictureDim).isEqualTo(LauncherSettings.DEFAULT_DRAWER_PICTURE_DIM)
        repo.setDrawerPictureDim(1.5f)
        assertThat(repo.settings.first().drawerPictureDim).isEqualTo(1f) // clamped on write
        repo.setDrawerPictureDim(0.3f)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("drawer_picture_dim", 0.3f)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().drawerPictureDim).isEqualTo(0.3f)
        restored.importRaw(mapOf("drawer_picture_dim" to 2.0)) // JSON hands a Double back
        assertThat(restored.settings.first().drawerPictureDim).isEqualTo(1f) // out of range: clamped on read
        restored.importRaw(mapOf("drawer_picture_dim" to "dark"))
        assertThat(restored.settings.first().drawerPictureDim).isEqualTo(LauncherSettings.DEFAULT_DRAWER_PICTURE_DIM) // wrong type dropped
    }

    @Test
    fun `long-press scale clamps on write and read, survives a backup round-trip and rejects a wrong type`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().longPressScale).isEqualTo(1.0f)
        repo.setLongPressScale(3f)
        assertThat(repo.settings.first().longPressScale).isEqualTo(2.0f)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("long_press_scale", 2.0f)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().longPressScale).isEqualTo(2.0f)
        restored.importRaw(mapOf("long_press_scale" to 0.1))
        assertThat(restored.settings.first().longPressScale).isEqualTo(0.5f) // out of range: clamped on read
        restored.importRaw(mapOf("long_press_scale" to "slow"))
        assertThat(restored.settings.first().longPressScale).isEqualTo(1.0f) // wrong type: dropped, no crash
    }
    /** The app drawer's background opacity (issue #21): opaque out of the box, a Float key like the dock's. */
    @Test
    fun `drawer background opacity defaults to opaque, clamps, survives a backup round-trip and rejects a wrong type`() = runTest {
        val repo = newRepository()
        assertThat(repo.settings.first().drawerBackgroundOpacity).isEqualTo(1.0f)
        repo.setDrawerBackgroundOpacity(1.4f)
        assertThat(repo.settings.first().drawerBackgroundOpacity).isEqualTo(1.0f)
        repo.setDrawerBackgroundOpacity(0.6f)
        assertThat(repo.settings.first().drawerBackgroundOpacity).isEqualTo(0.6f)
        val exported = repo.exportRaw()
        assertThat(exported).containsEntry("drawer_opacity", 0.6f)

        val restored = newRepository()
        restored.importRaw(exported)
        assertThat(restored.settings.first().drawerBackgroundOpacity).isEqualTo(0.6f)
        restored.importRaw(mapOf("drawer_opacity" to -0.5))
        assertThat(restored.settings.first().drawerBackgroundOpacity).isEqualTo(0f) // out of range: clamped on read
        restored.importRaw(mapOf("drawer_opacity" to "clear"))
        assertThat(restored.settings.first().drawerBackgroundOpacity).isEqualTo(1.0f) // wrong type: dropped, no crash
    }

    /** An older version restores a newer backup by storing the keys it does not know as Long; after the
     *  upgrade the typed Float/Int reads of those keys must not throw on every settings read. */
    @Test
    fun `numeric keys an older version stored as Long are repaired before the first typed read`() = runTest {
        val store = InMemoryDataStore()
        store.edit {
            it[longPreferencesKey("long_press_scale")] = 2L
            it[longPreferencesKey("icon_scale")] = 1L
            it[longPreferencesKey("drawer_icon_scale")] = 1L
            it[longPreferencesKey("drawer_columns")] = 5L
            it[longPreferencesKey("app_label_color")] = 0xFF000000L
            it[longPreferencesKey("drawer_label_color")] = 0xFFFFFFFFL
            it[stringPreferencesKey("dock_opacity")] = "half"
        }
        val settings = SettingsRepository(store).settings.first()
        assertThat(settings.longPressScale).isEqualTo(2.0f)
        assertThat(settings.iconScale).isEqualTo(1.0f)
        assertThat(settings.drawerIconScale).isEqualTo(1.0f)
        assertThat(settings.drawerColumns).isEqualTo(5)
        assertThat(settings.appLabelColor).isEqualTo(0xFF000000.toInt())
        assertThat(settings.drawerLabelColor).isEqualTo(0xFFFFFFFF.toInt())
        assertThat(settings.dockBackgroundOpacity).isEqualTo(0.35f) // not a number: dropped, the default is back
    }

    /**
     * Review round 13. And not numbers alone: 1.2.1 kept a key it did not know as the text or the truth value
     * its backup file gave it, so a setting this version added can be there in either. The first typed read
     * of it threw at every start of the home screen. It is taken out before that read, and the default applies.
     */
    @Test
    fun `a setting an older version stored in another type is dropped before the first typed read`() = runTest {
        val store = InMemoryDataStore()
        store.edit {
            it[stringPreferencesKey("search_hidden_apps")] = "yes"
            it[longPreferencesKey("drawer_search_at_bottom")] = 1L
            it[stringPreferencesKey("count_system_usage")] = "on"
            it[booleanPreferencesKey("weather_icon_size")] = true
            it[stringPreferencesKey("weather_icon_style")] = LauncherSettings.WEATHER_ICON_EMOJI
        }

        val settings = SettingsRepository(store).settings.first()

        assertThat(settings.searchHiddenApps).isFalse()
        assertThat(settings.drawerSearchAtBottom).isFalse()
        assertThat(settings.countSystemUsage).isFalse()
        assertThat(settings.weatherIconSize).isEqualTo(LauncherSettings.WEATHER_SIZE_STANDARD)
        // The file itself is right from then on: what was in its own type is all that is left.
        assertThat(store.data.first().asMap().keys.map { it.name }).containsExactly("weather_icon_style")
    }
}
