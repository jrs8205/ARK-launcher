package org.arkikeskus.launcher.data.backup

import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.arkikeskus.launcher.data.ShortcutCopies
import org.arkikeskus.launcher.data.ShortcutPinLock
import kotlinx.coroutines.test.runTest
import org.arkikeskus.launcher.data.FakeAppRowResolver
import org.arkikeskus.launcher.data.InMemoryDataStore
import org.arkikeskus.launcher.data.SettingsRepository
import org.arkikeskus.launcher.data.HiddenAppsPassword
import org.arkikeskus.launcher.data.local.HomeItemEntity
import org.arkikeskus.launcher.data.local.HomeItemDao
import org.arkikeskus.launcher.data.local.LauncherDatabase
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Restoring a backup end to end: the mapping, the settings import and the layout write. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupRepositoryTest {

    private lateinit var db: LauncherDatabase
    private lateinit var dao: HomeItemDao
    private val settings = SettingsRepository(InMemoryDataStore())
    private val resolver = FakeAppRowResolver()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LauncherDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.homeItemDao()
    }

    @After
    fun tearDown() = db.close()

    private fun repo(homeItemDao: HomeItemDao = dao) =
        BackupRepository(RuntimeEnvironment.getApplication(), homeItemDao, settings, resolver, screensaver())

    private fun doc(settings: Map<String, Any>, vararg items: BackupItem, mainUserSerial: Long? = null) =
        BackupDocument(BackupCodec.FORMAT, "test", 0L, settings, items.toList(), mainUserSerial)

    @Test fun newRecordsStoreFortyThousandRounds() = runTest {
        val context = RuntimeEnvironment.getApplication()
        HiddenAppsPassword(context).replace("Trail")
        val bytes = context.noBackupFilesDir.resolve("drawer-password").readBytes()
        assertThat(java.nio.ByteBuffer.wrap(bytes).getInt(4)).isEqualTo(40_000)
    }

    @Test fun olderRecordsKeepTheirCountAndIgnoreOuterSpaces() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val salt = ByteArray(16) { it.toByte() }
        val spec = javax.crypto.spec.PBEKeySpec("Trail".toCharArray(), salt, 15_000, 256)
        val hash = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val old = java.nio.ByteBuffer.allocate(56).putInt(1).putInt(15_000).put(salt).put(hash)
        context.noBackupFilesDir.resolve("drawer-password").writeBytes(old.array())
        val fresh = HiddenAppsPassword(context)
        assertThat(fresh.matches("Trail")).isTrue()
        assertThat(fresh.matches("  Trail ")).isTrue()
    }

    @Test fun loadingAndSavingRemoveStrayPasswordFilesOnly() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val passwords = HiddenAppsPassword(context)
        val stray = context.noBackupFilesDir.resolve("drawer123.tmp")
        val other = context.noBackupFilesDir.resolve("other.tmp")
        other.writeText("other")
        stray.writeBytes(ByteArray(56))
        passwords.load()
        assertThat(stray.exists()).isFalse()
        stray.writeBytes(ByteArray(56))
        passwords.replace("Trail")
        assertThat(stray.exists()).isFalse()
        assertThat(other.readText()).isEqualTo("other")
    }

    @Test fun impossibleRecordsAreRemoved() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val file = context.noBackupFilesDir.resolve("drawer-password")
        for ((version, rounds) in listOf(2 to 15_000, 1 to 0, 1 to 1_000_001)) {
            file.writeBytes(java.nio.ByteBuffer.allocate(56).putInt(version).putInt(rounds).array())
            val passwords = HiddenAppsPassword(context)
            passwords.load()
            assertThat(passwords.state.value.ready).isTrue()
            assertThat(passwords.state.value.set).isFalse()
            assertThat(file.exists()).isFalse()
        }
    }

    @Test fun passwordIsSaltedAndReadBackOnlyAsAVerifier() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val passwords = HiddenAppsPassword(context)
        val file = context.noBackupFilesDir.resolve("drawer-password")
        passwords.replace("  Trail  ")
        val first = file.readBytes()
        passwords.replace("Trail")
        val second = file.readBytes()
        assertThat(first).hasLength(56)
        assertThat(first.decodeToString()).doesNotContain("Trail")
        assertThat(first.copyOfRange(8, 24)).isNotEqualTo(second.copyOfRange(8, 24))
        assertThat(first.copyOfRange(24, 56)).isNotEqualTo(second.copyOfRange(24, 56))
        val fresh = HiddenAppsPassword(context)
        fresh.load()
        assertThat(fresh.matches("Trail")).isTrue()
        val started = System.nanoTime()
        repeat(5) { assertThat(fresh.matches("trail")).isFalse() }
        println("Average check (ms) = " + (System.nanoTime() - started) / 5_000_000.0)
        passwords.replace("next")
        assertThat(passwords.matches("Trail")).isFalse()
        assertThat(passwords.matches("next")).isTrue()
        passwords.replace(null)
        assertThat(file.exists()).isFalse()
        assertThat(passwords.matches("next")).isFalse()
    }

    @Test fun exportingAndRestoringNeverTouchThePassword() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val passwords = HiddenAppsPassword(context)
        val file = context.noBackupFilesDir.resolve("drawer-password")
        val backup = repo()
        val before = backup.exportDocument(0, "test")
        passwords.replace("Unlisted")
        val bytes = file.readBytes()
        val exported = BackupCodec.encode(backup.exportDocument(0, "test"))
        assertThat(BackupCodec.decode(exported).settings).isEqualTo(before.settings)
        assertThat(exported).doesNotContain("Unlisted")
        assertThat(exported).doesNotContain("drawer-password")
        val forged = doc(mapOf("home_columns" to 4, "drawer-password" to bytes.decodeToString(), "hidden_apps_password" to "Another"))
        backup.restoreDocument(forged, emptyList())
        assertThat(file.readBytes()).isEqualTo(bytes)
        assertThat(HiddenAppsPassword(context).matches("Unlisted")).isTrue()
        passwords.replace(null)
        backup.restoreDocument(forged, emptyList())
        assertThat(file.exists()).isFalse()
        assertThat(HiddenAppsPassword(context).matches("Another")).isFalse()
    }

    @Test
    fun restore_keepsOnlyAppsInstalledInTheLaunchersProfile() = runTest {
        resolver.ownSerial = 0L
        val backup = doc(
            mapOf("home_columns" to 4),
            BackupItem(1, -1, null, "a", "A", true, null, 0, 0, 0),
            BackupItem(2, -1, null, "w", "W", true, null, 0, 1, 0), // only a work-profile copy here
        )

        val result = repo().restoreDocument(backup, installedApps = listOf("a/A/0", "w/W/10"))

        assertThat(dao.getAll().map { it.key }).containsExactly("a/A/0")
        assertThat(result.skipped).isEqualTo(1)
    }

    @Test
    fun restore_pointsSettingsAppKeysAtThisDevicesProfile() = runTest {
        resolver.ownSerial = 0L
        val backup = doc(
            mapOf("dock_favorites" to "a/A/5\nw/W/12", "left_swipe_app_key" to "a/A/5"),
            mainUserSerial = 5L,
        )

        repo().restoreDocument(backup, installedApps = listOf("a/A/0"))

        // The older file's dock key list restores as dock rows of this profile (DockBackupTest).
        assertThat(dao.getContainer(org.arkikeskus.launcher.data.local.HomeItemEntity.DOCK).map { it.key }).containsExactly("a/A/0")
        assertThat(settings.legacyDockFavorites()).isEmpty()
        assertThat(settings.settings.first().leftSwipeAppKey).isEqualTo("a/A/0")
    }

    @Test
    fun restore_dropsShortcutsTheSystemNoLongerHas_andPinsTheRest() = runTest {
        resolver.ownSerial = 0L
        resolver.missing["p"] = setOf("gone")
        // The layout being replaced pinned a shortcut of another app: its pin is released.
        dao.insert(org.arkikeskus.launcher.data.local.HomeItemEntity(packageName = "q", shortcutId = "old", page = 0, cellX = 0, cellY = 0))
        dao.insert(HomeItemEntity(containerId = 999, packageName = "orphan", shortcutId = "old", page = 0, cellX = 0, cellY = 0))
        val backup = doc(
            mapOf("home_columns" to 4, "shortcut_labels" to "p/kept/0\tNews\np/gone/0\tShop"),
            BackupItem(10, -2, "Web", "", "", true, null, 0, 0, 0),
            BackupItem(1, 10, null, "p", "", true, "kept", 0, 0, 0),
            BackupItem(2, 10, null, "p", "", true, "gone", 0, 1, 0),
        )

        val result = repo().restoreDocument(backup, installedApps = listOf("p/P/0"))

        assertThat(dao.getContainerOrdered(HomeItemEntity.DOCK).map { it.shortcutId }).containsExactly("kept")
        assertThat(dao.getById(10)).isNull()
        assertThat(settings.shortcutLabels.first()).containsExactly("p/kept/0", "News")
        assertThat(result.skipped).isEqualTo(2)
        assertThat(resolver.pins).containsExactly("p" to 0L, listOf("kept"), "q" to 0L, emptyList<String>(), "orphan" to 0L, emptyList<String>())
    }

    @Test fun aMixedFolderSurvivesAFileRoundTripAndAnAbsentBrowserIsSkipped() = runTest {
        val folder = dao.insert(HomeItemEntity(folderName = "Web", page = 0, cellX = 2, cellY = 0))
        val app = HomeItemEntity(containerId = folder, packageName = "mail", className = "Main", page = 0, cellX = 0, cellY = 0)
        dao.insert(app)
        listOf("one", "https://two").forEachIndexed { index, id ->
            dao.insert(app.copy(packageName = "browser", className = "", shortcutId = id, cellX = index + 1))
        }
        val backup = repo()
        val file = BackupCodec.decode(BackupCodec.encode(backup.exportDocument(0, "1.4.0")))
        backup.restoreDocument(file, installedApps = listOf("mail/Main/0", "browser/Main/0"))
        assertThat(dao.getContainerOrdered(folder).map { it.shortcutId }).containsExactly(null, "one", "https://two").inOrder()
        assertThat(resolver.pins["browser" to 0L]).containsExactly("one", "https://two")
        backup.restoreDocument(file, installedApps = listOf("mail/Main/0"))
        assertThat(dao.getAt(HomeItemEntity.HOME, 0, 2, 0)!!.packageName).isEqualTo("mail")
        assertThat(resolver.pins["browser" to 0L]).isEmpty()
    }

    // --- Write order ------------------------------------------------------------------------------

    /** Runs [beforeReplace] right before the layout write, then writes (or, with [fail], throws). */
    private class ObservedDao(
        private val inner: HomeItemDao,
        private val fail: Boolean = false,
        private val beforeReplace: suspend () -> Unit = {},
    ) : HomeItemDao by inner {
        override suspend fun replaceEveryProfile(items: List<org.arkikeskus.launcher.data.local.HomeItemEntity>) {
            beforeReplace()
            if (fail) throw IllegalStateException("disk full")
            inner.replaceEveryProfile(items)
        }
    }

    @Test
    fun restore_writesTheSettingsBeforeTheLayout() = runTest {
        // A death between the two writes must leave the current layout intact: the destructive
        // layout replacement is the last step.
        var columnsWhenTheLayoutWasWritten = 0
        val observed = ObservedDao(dao) { columnsWhenTheLayoutWasWritten = settings.settings.first().homeColumns }
        val backup = doc(mapOf("home_columns" to 6), BackupItem(1, -1, null, "a", "A", true, null, 0, 5, 0))

        repo(observed).restoreDocument(backup, installedApps = listOf("a/A/0"))

        assertThat(columnsWhenTheLayoutWasWritten).isEqualTo(6)
        assertThat(dao.getAll().map { it.key }).containsExactly("a/A/0")
    }

    @Test fun onlyACommittedRestoreDropsTheReplacedShortcutCopy() = runTest {
        val copies = ShortcutCopies(RuntimeEnvironment.getApplication())
        val original = HomeItemEntity(packageName = "browser", shortcutId = "page", page = 0, cellX = 0, cellY = 0)
        val row = original.copy(id = dao.insert(original))
        copies.save(dao, row, "Page", androidx.core.graphics.createBitmap(168, 168)) { true }
        val empty = doc(mapOf("home_columns" to 4))
        val failed = runCatching { repo(ObservedDao(dao, fail = true)).restoreDocument(empty, emptyList()) }
        assertThat(failed.exceptionOrNull()).hasMessageThat().isEqualTo("disk full")
        assertThat(copies.read(row)?.label).isEqualTo("Page")
        repo().restoreDocument(empty, emptyList())
        assertThat(copies.read(row)).isNull()
    }

    @Test fun aWriteWaitingBehindTheLastRemovalCannotRecreateTheFile() = runTest {
        val copies = ShortcutCopies(RuntimeEnvironment.getApplication())
        val original = HomeItemEntity(packageName = "browser", shortcutId = "page", page = 0, cellX = 0, cellY = 0)
        val row = original.copy(id = dao.insert(original))
        val image = androidx.core.graphics.createBitmap(168, 168)
        lateinit var save: kotlinx.coroutines.Job
        ShortcutPinLock.withLock {
            save = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                copies.save(dao, row, "Late", image) { true }
            }
            dao.replaceEveryProfile(emptyList())
        }
        save.join()
        assertThat(copies.read(row)).isNull()
    }

    @Test
    fun restore_putsTheSettingsBackWhenTheLayoutWriteFails() = runTest {
        settings.setHomeColumns(5)
        dao.insert(org.arkikeskus.launcher.data.local.HomeItemEntity(packageName = "x", className = "X", page = 0, cellX = 0, cellY = 0))
        val backup = doc(mapOf("home_columns" to 6), BackupItem(1, -1, null, "a", "A", true, null, 0, 0, 0))

        val failure = runCatching { repo(ObservedDao(dao, fail = true)).restoreDocument(backup, listOf("a/A/0")) }

        assertThat(failure.isFailure).isTrue()
        assertThat(settings.settings.first().homeColumns).isEqualTo(5)
        assertThat(dao.getAll().map { it.key }).containsExactly("x/X/0")
    }

    private fun screensaver() =
        org.arkikeskus.launcher.data.screensaver.ScreensaverSettingsStore(RuntimeEnvironment.getApplication())
}
