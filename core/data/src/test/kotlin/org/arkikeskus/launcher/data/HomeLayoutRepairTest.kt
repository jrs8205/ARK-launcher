package org.arkikeskus.launcher.data

import android.os.Process
import androidx.room.Room
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.arkikeskus.launcher.data.local.HomeItemDao
import org.arkikeskus.launcher.data.local.HomeItemEntity
import org.arkikeskus.launcher.data.local.HomeItemEntity.Companion.HOME
import org.arkikeskus.launcher.data.local.LauncherDatabase
import org.arkikeskus.launcher.model.AppItem
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The home layout's self-repair paths (folder give-backs, the startup ghost sweep) against a real
 * in-memory Room database, so the unique cell index and the transactions are exercised too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeLayoutRepairTest {

    private lateinit var db: LauncherDatabase
    private lateinit var dao: HomeItemDao
    private lateinit var repo: HomeLayoutRepository
    private val resolver = FakeAppRowResolver()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LauncherDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.homeItemDao()
        repo = HomeLayoutRepository(db, dao, resolver)
    }

    @After
    fun tearDown() = db.close()

    private fun app(pkg: String) = AppItem(pkg, "$pkg.Main", Process.myUserHandle(), 0L, pkg)

    private suspend fun homeApp(pkg: String, x: Int, y: Int = 0, id: Long = 0, cls: String = "$pkg.Main") = dao.insert(
        HomeItemEntity(id = id, packageName = pkg, className = cls, page = 0, cellX = x, cellY = y),
    )

    private suspend fun shortcut(pkg: String, id: String, x: Int, container: Long = HOME) = dao.insert(
        HomeItemEntity(containerId = container, packageName = pkg, shortcutId = id, page = 0, cellX = x, cellY = 0),
    )

    @Test fun folderPinsSurviveUntilTheirLastRowIsRemoved() = runTest {
        val f = folder(1, "a")
        val row = shortcut("web", "one", 1, f)
        shortcut("web", "two", 2, f)
        val copy = shortcut("web", "one", 2)
        assertThat(repo.homeShortcutIds("web", 0)).containsExactly("one", "two")
        assertThat(repo.removeShortcut(copy)!!.shortcutIds).containsExactly("one", "two")
        assertThat(repo.removeShortcut(row)!!.shortcutIds).containsExactly("two")
        assertThat(dao.getContainerOrdered(f).map { it.cellX }).containsExactly(0, 1).inOrder()
    }

    @Test fun appDroppedOnBrowserPageFoldsWithThatRow() = runTest {
        val web = dao.insert(HomeItemEntity(packageName = "browser", className = "browser.Main", shortcutId = "page",
            page = 0, cellX = 1, cellY = 0))
        repo.placeAt(app("browser"), 0, 1, 0, 4, 6, "Mixed", shownShortcutId = web)
        val target = dao.getAt(HOME, 0, 1, 0)!!
        assertThat(target.isFolder).isTrue()
        assertThat(dao.getContainerOrdered(target.id).map { it.id }.first()).isEqualTo(web)
    }

    @Test fun twoBrowserPagesKeepTheirRowsThroughReorderSortAndPullOut() = runTest {
        val a = shortcut("browser", "a", 0)
        val b = shortcut("browser", "b", 1)
        val copy = shortcut("browser", "a", 2)
        assertThat(repo.dropOnTile(a, HOME, b, HOME, "Web")).isTrue()
        val f = dao.getAt(HOME, 0, 1, 0)!!.id
        assertThat(repo.dropOnTile(copy, HOME, f, HOME, "Web")).isFalse()
        assertThat(dao.getById(copy)!!.containerId).isEqualTo(HOME)
        val app = homeApp("browser", 3)
        assertThat(repo.dropOnTile(app, HOME, f, HOME, "Web")).isTrue()
        repo.moveWithinFolder(f, a, b)
        assertThat(dao.getContainerOrdered(f).map { it.id }).containsExactly(a, b, app).inOrder()
        repo.sortFolderRows(f, listOf(app, b, a))
        assertThat(dao.getContainerOrdered(f).map { it.id }).containsExactly(app, b, a).inOrder()
        assertThat(repo.removeFromFolder(a, f, 4, 6)).isTrue()
        assertThat(dao.getById(a)!!.containerId).isEqualTo(HOME)
        assertThat(repo.moveOutOfFolderTo(b, f, 0, 0, 2, 4, 6, "Web")).isEqualTo(PlaceResult.Placed)
        assertThat(dao.getAt(HOME, 0, 1, 0)!!.id).isEqualTo(app)
        assertThat(dao.getAt(HOME, 0, 0, 2)!!.id).isEqualTo(b)
    }

    @Test fun aDockFolderPromotesItsLastBrowserPageInPlace() = runTest {
        val dock = HomeItemEntity.DOCK
        val target = dao.insert(HomeItemEntity(containerId = dock, packageName = "browser", className = "Main", page = 0, cellX = 0, cellY = 0))
        val web = shortcut("browser", "a", 0)
        assertThat(repo.dropOnTile(web, HOME, target, dock, "Web")).isTrue()
        val f = dao.getContainerOrdered(dock).single().id
        assertThat(repo.removeFromFolder(target, f, 4, 6)).isTrue()
        assertThat(dao.getAt(dock, 0, 0, 0)!!.id).isEqualTo(web)
        assertThat(dao.getById(f)).isNull()
    }

    @Test fun aDockPageStaysWhenTheHomeCellCannotTakeIt() = runTest {
        val dock = HomeItemEntity.DOCK
        val page = shortcut("browser", "page", 0, dock)
        val hidden = shortcut("browser", "hidden", 0)
        dao.insert(HomeItemEntity(widgetProvider = "clock/W", page = 0, cellX = 1, cellY = 0, spanX = 2))
        assertThat(repo.moveDockShortcutToHome(page, 0, 0, 0, null, "Pages")).isFalse()
        assertThat(repo.moveDockShortcutToHome(page, 0, 2, 0, null, "Pages")).isFalse()
        assertThat(repo.moveDockShortcutToHome(page, 0, 3, 0, hidden, "Pages")).isFalse()
        assertThat(dao.getAt(dock, 0, 0, 0)?.id).isEqualTo(page)
    }


    @Test fun aFolderRemovalReportsEachLostPinWithTheCopiesInOtherProfiles() = runTest {
        val first = folder(0)
        shortcut("web", "one", 0, first)
        shortcut("web", "two", 1, first)
        repo.inProfile(2) {
            val other = folder(0)
            shortcut("web", "one", 0, other)
            dao.insert(HomeItemEntity(containerId = other, packageName = "web", shortcutId = "work", userSerial = 10,
                page = 0, cellX = 1, cellY = 0))
        }
        repo.removeFolder(first, keepShortcutChildren = true)
        assertThat(dao.getContainerOrdered(first).map { it.shortcutId }).containsExactly("one", "two")
        val (_, lost) = repo.trackPinRemoval { repo.removeFolder(first) }
        assertThat(lost.map { it.removedShortcutId }).containsExactly("one", "two")
        lost.forEach { assertThat(it.shortcutIds).containsExactly("one") }
        assertThat(repo.homeShortcutIds("web", 10)).containsExactly("work")
    }

    @Test fun aPageWithAHiddenShortcutChildOnlyGoesAfterConfirmedLoss() = runTest {
        val f = folder(0)
        dao.moveById(f, HOME, 1, 0, 0)
        shortcut("web", "old", 0, f)
        shortcut("web", "elsewhere", 0)
        assertThat(repo.removeEmptyPage(1, purge = true)).isFalse()
        resolver.missing["web"] = setOf("old")
        val (removed, lost) = repo.trackPinRemoval { repo.removeEmptyPage(1, purge = true) }
        assertThat(removed).isTrue()
        assertThat(lost).containsExactly(RemainingPins("web", 0, listOf("elsewhere"), "old"))
    }

    @Test fun withdrawingOnePagePromotesTheOtherIntoItsHomeFoldersCell() = runTest {
        val f = folder(2)
        shortcut("web", "gone", 0, f)
        val kept = shortcut("web", "kept", 1, f)
        assertThat(repo.removeMissingShortcuts("web", 0)).isEqualTo(0)
        resolver.missing["web"] = setOf("gone")
        assertThat(repo.removeMissingShortcuts("web", 0)).isEqualTo(1)
        assertThat(dao.getAt(HOME, 0, 2, 0)!!.id).isEqualTo(kept)
    }

    @Test fun aFolderDropRefusesChangedRowsAndKeepsTheSourceWhenHomeIsFull() = runTest {
        val f = folder(0)
        val a = shortcut("browser", "a", 0, f)
        val b = shortcut("browser", "b", 1, f)
        assertThat(repo.dropOnTile(a, f, f, HOME, "Web")).isFalse()
        assertThat(repo.dropOnTile(a, HOME, b, HOME, "Web")).isFalse()
        for (page in 1 until HomeLayoutRepository.MAX_PAGES) {
            dao.insert(HomeItemEntity(widgetProvider = "w/W", appWidgetId = page, page = page, cellX = 0, cellY = 0))
        }
        assertThat(repo.removeFromFolder(a, f, 1, 1)).isFalse()
        assertThat(repo.moveOutOfFolderTo(a, f, 1, 0, 0, 1, 1, "Web")).isEqualTo(PlaceResult.HomeFull)
        assertThat(dao.getContainerOrdered(f).map { it.id }).containsExactly(a, b).inOrder()
        repo.inProfile(2) { assertThat(repo.dropOnTile(a, f, b, HOME, "Web")).isFalse() }
    }

    @Test fun anIconArrivingAtAFreeDropCellIsNeverSwappedOrAddedToAFolder() = runTest {
        val page = shortcut("browser", "page", 0)
        val f = folder(1, "mail")
        val child = shortcut("browser", "child", 1, f)
        val arrived = homeApp("maps", 2)
        val moved = repo.moveFolder(page, 0, 2, 0)
        val lifted = repo.moveOutOfFolderTo(child, f, 0, 2, 0, 4, 6, "Web", allowTileDrop = false)
        assertThat(moved to lifted).isEqualTo(false to PlaceResult.Blocked)
        assertThat(dao.getAt(HOME, 0, 2, 0)!!.id).isEqualTo(arrived)
        assertThat(dao.getById(child)!!.containerId).isEqualTo(f)
        assertThat(dao.getAt(HOME, 0, 0, 0)!!.id).isEqualTo(page)
    }

    @Test fun droppingOnTheSameAppKeepsTheTileAndRepairsTheFolderOnEitherSurface() = runTest {
        for (surface in listOf(HomeItemEntity.DOCK, HOME)) {
            val f = folder(0, "maps", "mail")
            dao.moveById(f, surface, 0, 0, 0)
            val (maps, mail) = dao.getContainerOrdered(f)
            val target = dao.insert(maps.copy(id = 0, containerId = surface, cellX = 1))
            assertThat(repo.dropOnTile(maps.id, f, target, surface, "Apps")).isTrue()
            assertThat(dao.getById(maps.id)).isNull()
            assertThat(dao.getById(f)).isNull()
            assertThat(dao.getAt(surface, 0, 0, 0)?.id).isEqualTo(mail.id)
            assertThat(dao.getAt(surface, 0, 1, 0)?.id).isEqualTo(target)
        }
    }

    @Test fun droppingOnAnotherTileRepairsAndRenumbersTheSourceOnEitherSurface() = runTest {
        for (surface in listOf(HomeItemEntity.DOCK, HOME)) {
            val f = folder(0, "maps", "mail", "clock")
            dao.moveById(f, surface, 0, 0, 0)
            val (maps, mail, clock) = dao.getContainerOrdered(f)
            dao.insert(maps.copy(id = 0, containerId = surface, cellX = 3))
            val tile = dao.insert(maps.copy(id = 0, packageName = "notes", containerId = surface, cellX = 1))
            assertThat(repo.dropOnTile(maps.id, f, tile, surface, "Other")).isTrue()
            val other = dao.getAt(surface, 0, 1, 0)!!
            assertThat(dao.getContainerOrdered(other.id).map { it.id }).containsExactly(tile, maps.id).inOrder()
            assertThat(dao.getContainerOrdered(f).map { it.cellX }).containsExactly(0, 1).inOrder()
            assertThat(repo.dropOnTile(mail.id, f, other.id, surface, "Other")).isTrue()
            assertThat(dao.getContainerOrdered(other.id).last().id).isEqualTo(mail.id)
            assertThat(dao.getAt(surface, 0, 0, 0)?.id).isEqualTo(clock.id)
        }
    }

    @Test fun aPagePinnedOnlyInADockFolderSurvivesRemovalElsewhere() = runTest {
        val f = folder(0, "mail")
        dao.moveById(f, HomeItemEntity.DOCK, 0, 0, 0)
        val page = shortcut("browser", "kept", 1, f)
        assertThat(repo.shortcutOwners.first()).containsExactly("browser" to 0L)
        assertThat(repo.homeShortcutIds("browser", 0)).containsExactly("kept")
        assertThat(dao.validShortcutRows().map { it.id }).containsExactly(page)
        val old = shortcut("browser", "gone", 0)
        val (_, lost) = repo.trackPinRemoval { repo.removeShortcut(old) }
        assertThat(lost.single().shortcutIds).containsExactly("kept")
    }

    @Test fun aFolderChildCannotMoveAsAGridRow() = runTest {
        val f = folder(0, "mail", "maps")
        val child = dao.getContainerOrdered(f).first()
        assertThat(repo.moveFolder(child.id, 0, 2, 0)).isFalse()
        assertThat(dao.getById(child.id)).isEqualTo(child)
    }

    @Test fun aVanishedSourceCannotCreateADockFolder() = runTest {
        val dock = HomeItemEntity.DOCK
        val tile = dao.insert(HomeItemEntity(containerId = dock, packageName = "maps", className = "maps.Main", page = 0, cellX = 0, cellY = 0))
        repo.dropAppOnDockTile(app("mail"), HOME, tile, "Apps")
        assertThat(dao.getContainer(dock).single().id).isEqualTo(tile)
    }

    @Test fun aChangedShortcutTargetRefusesTheDropFromTheDrawerOrDock() = runTest {
        val old = shortcut("browser", "old", 0)
        dao.deleteById(old)
        val arrived = homeApp("notes", 0)
        val dock = dao.insert(HomeItemEntity(containerId = HomeItemEntity.DOCK, packageName = "maps", className = "maps.Main", page = 0, cellX = 0, cellY = 0))
        assertThat(repo.placeAt(app("mail"), 0, 0, 0, 4, 6, "Apps", old)).isEqualTo(PlaceResult.Blocked)
        assertThat(repo.moveDockAppToHome(app("maps"), 0, 0, 0, 4, 6, "Apps", old)).isEqualTo(PlaceResult.Blocked)
        assertThat(dao.getAt(HOME, 0, 0, 0)?.id).isEqualTo(arrived)
        assertThat(dao.getById(dock)?.containerId).isEqualTo(HomeItemEntity.DOCK)
    }

    @Test fun anUnseenPageSendsAnIncomingAppToAFreeCell() = runTest {
        val hidden = shortcut("browser", "private", 0)
        assertThat(repo.placeAt(app("mail"), 0, 0, 0, 4, 6, "Apps")).isEqualTo(PlaceResult.Placed)
        assertThat(dao.getAt(HOME, 0, 0, 0)?.id).isEqualTo(hidden)
        assertThat(dao.getAt(HOME, 0, 1, 0)?.packageName).isEqualTo("mail")
        dao.insert(HomeItemEntity(containerId = HomeItemEntity.DOCK, packageName = "maps", className = "maps.Main", page = 0, cellX = 0, cellY = 0))
        assertThat(repo.moveDockAppToHome(app("maps"), 0, 0, 0, 4, 6, "Apps")).isEqualTo(PlaceResult.Placed)
        assertThat(dao.getAt(HOME, 0, 0, 0)?.id).isEqualTo(hidden)
        assertThat(dao.getAt(HOME, 0, 2, 0)?.packageName).isEqualTo("maps")
    }

    @Test fun aSweepReleasesThePinsOfMisplacedRowsWhenTheyActuallyGo() = runTest {
        shortcut("browser", "dock", 0, HomeItemEntity.DOCK)
        shortcut("browser", "orphan", 0, 999)
        shortcut("browser", "kept", 0)
        assertThat(repo.trackPinRemoval { Unit }.second).isEmpty()
        val (_, lost) = repo.trackPinRemoval { repo.removeStaleAppRows { _, _ -> true } }
        assertThat(lost.map { it.removedShortcutId }).containsExactly("orphan")
        lost.forEach { assertThat(it.shortcutIds).containsExactly("dock", "kept") }
    }

    private fun launchable(vararg classes: String) = PackageTargets.Launchable(classes.toList())

    private suspend fun folder(x: Int, vararg children: String): Long {
        val id = dao.insert(HomeItemEntity(folderName = "F", page = 0, cellX = x, cellY = 0))
        children.forEachIndexed { i, pkg ->
            dao.insert(HomeItemEntity(containerId = id, packageName = pkg, className = "$pkg.Main", page = 0, cellX = i, cellY = 0))
        }
        return id
    }

    private suspend fun homeKeys() = dao.getContainer(HOME).filter { it.isApp }.map { it.packageName }

    @Test
    fun removeFromFolder_mergesIntoTheIconAlreadyOnHome() = runTest {
        homeApp("a", x = 0)
        val f = folder(1, "a", "b", "c")

        repo.removeFromFolder(app("a"), f, columns = 4, rows = 6)

        assertThat(homeKeys()).containsExactly("a")
        assertThat(dao.getContainerOrdered(f).map { it.packageName }).containsExactly("b", "c").inOrder()
        assertThat(dao.getContainerOrdered(f).map { it.cellX }).containsExactly(0, 1).inOrder()
    }

    @Test
    fun dissolve_dropsTheLastChildWhenItsAppIsAlreadyOnHome() = runTest {
        homeApp("a", x = 0)
        val f = folder(1, "a", "b")

        repo.removeFromFolder(app("b"), f, columns = 4, rows = 6)

        assertThat(dao.getById(f)).isNull()
        assertThat(homeKeys()).containsExactly("a", "b")
        assertThat(dao.getAt(HOME, 0, 1, 0)).isNull() // the folder's cell is simply empty now
        assertThat(dao.getAll().none { it.containerId == f }).isTrue()
    }

    @Test
    fun dissolve_stillPromotesTheLastChildOntoTheFolderCell() = runTest {
        val f = folder(2, "a", "b")

        repo.removeFromFolder(app("b"), f, columns = 4, rows = 6)

        assertThat(dao.getById(f)).isNull()
        assertThat(dao.getAt(HOME, 0, 2, 0)?.packageName).isEqualTo("a")
    }

    @Test
    fun sweep_deletesDuplicateRowsOfOneApp_keepingTheLowestId() = runTest {
        homeApp("a", x = 3, id = 7)
        homeApp("a", x = 1, id = 5)
        homeApp("b", x = 2, id = 6)
        val f = folder(0, "c", "c", "d")

        repo.removeStaleAppRows { _, _ -> true }

        val home = dao.getContainer(HOME).filter { it.isApp }
        assertThat(home.map { it.id }).containsExactly(5L, 6L)
        assertThat(dao.getContainerOrdered(f).map { it.packageName }).containsExactly("c", "d").inOrder()
        assertThat(dao.getContainerOrdered(f).map { it.cellX }).containsExactly(0, 1).inOrder()
    }

    @Test
    fun sweep_keepsTheSameAppOnHomeAndInsideAFolder() = runTest {
        homeApp("a", x = 1)
        val f = folder(0, "a", "b")

        repo.removeStaleAppRows { _, _ -> true }

        assertThat(homeKeys()).containsExactly("a")
        assertThat(dao.getContainerOrdered(f).map { it.packageName }).containsExactly("a", "b")
    }

    // --- Renamed launcher activities, vanished shortcuts, under-filled folders ------------------

    @Test
    fun sweep_followsALauncherActivityTheAppRenamed() = runTest {
        homeApp("a", x = 2, y = 1, cls = "a.Old")
        resolver.targets["a"] = launchable("a.New")

        repo.removeStaleAppRows { _, _ -> true }

        val row = dao.getContainer(HOME).single()
        assertThat(row.className).isEqualTo("a.New")
        assertThat(Triple(row.page, row.cellX, row.cellY)).isEqualTo(Triple(0, 2, 1))
    }

    @Test
    fun sweep_deletesARowWhoseActivityIsGoneOrAmbiguous() = runTest {
        homeApp("b", x = 0, cls = "b.Old")
        homeApp("c", x = 1, cls = "c.Old")
        homeApp("ok", x = 2, cls = "ok.Main")
        resolver.targets["b"] = launchable("b.One", "b.Two")
        resolver.targets["c"] = launchable()
        resolver.targets["ok"] = launchable("ok.Main", "ok.Other")

        repo.removeStaleAppRows { _, _ -> true }

        assertThat(homeKeys()).containsExactly("ok")
    }

    @Test
    fun sweep_dropsARenamedRowWhenTheNewActivityIsAlreadyOnHome() = runTest {
        homeApp("a", x = 0, cls = "a.Old", id = 1)
        homeApp("a", x = 1, cls = "a.New", id = 2)
        resolver.targets["a"] = launchable("a.New")

        repo.removeStaleAppRows { _, _ -> true }

        assertThat(dao.getContainer(HOME).map { it.id }).containsExactly(2L)
    }

    @Test
    fun sweep_leavesRowsAloneWhenThePackageStateIsUnknown() = runTest {
        // Unknown = a disabled app, a paused profile or a failed query: never remapped or deleted.
        homeApp("d", x = 0, cls = "d.Old")

        repo.removeStaleAppRows { _, _ -> true }

        assertThat(dao.getContainer(HOME).single().className).isEqualTo("d.Old")
    }

    @Test
    fun sweep_repairsFolderChildrenAndDissolvesTheFolder() = runTest {
        val f = dao.insert(HomeItemEntity(folderName = "F", page = 0, cellX = 3, cellY = 2))
        dao.insert(HomeItemEntity(containerId = f, packageName = "x", className = "x.Old", page = 0, cellX = 0, cellY = 0))
        dao.insert(HomeItemEntity(containerId = f, packageName = "y", className = "y.Old", page = 0, cellX = 1, cellY = 0))
        resolver.targets["x"] = launchable("x.New")
        resolver.targets["y"] = launchable()

        repo.removeStaleAppRows { _, _ -> true }

        assertThat(dao.getById(f)).isNull()
        val promoted = dao.getAt(HOME, 0, 3, 2)!!
        assertThat(promoted.key).isEqualTo("x/x.New/0")
    }

    @Test
    fun sweep_dissolvesFoldersAlreadyLeftWithOneOrNoApps() = runTest {
        val empty = folder(0)
        val single = folder(1, "a")

        repo.removeStaleAppRows { _, _ -> true }

        assertThat(dao.getById(empty)).isNull()
        assertThat(dao.getById(single)).isNull()
        assertThat(dao.getAt(HOME, 0, 1, 0)?.packageName).isEqualTo("a")
    }

    @Test
    fun sweep_deletesOnlyShortcutsTheSystemDefinitelyNoLongerHas() = runTest {
        shortcut("p", "gone", x = 0)
        shortcut("p", "kept", x = 1)
        shortcut("q", "unanswered", x = 2)
        resolver.missing["p"] = setOf("gone")

        repo.removeStaleAppRows { _, _ -> true }

        assertThat(dao.getContainer(HOME).map { it.shortcutId }).containsExactly("kept", "unanswered")
    }

    @Test
    fun sweep_keepsShortcutRowsInsideAFolder() = runTest {
        val f = folder(0, "a", "b")
        val pinned = shortcut("p", "s", x = 2, container = f)

        repo.removeStaleAppRows { _, _ -> true }

        assertThat(dao.getContainerOrdered(f).last().id).isEqualTo(pinned)
    }

    @Test
    fun sweep_keepsAppsThatAreOnlyHiddenForNow() = runTest {
        // An app on ejected storage reads as "not installed" until the card is back.
        homeApp("sd", x = 0)
        homeApp("gone", x = 1)
        resolver.unavailable += "sd"

        repo.removeStaleAppRows { pkg, _ -> pkg !in setOf("sd", "gone") }

        assertThat(homeKeys()).containsExactly("sd")
    }

    // --- Removing a folder outright --------------------------------------------------------------

    @Test
    fun removeFolder_deletesTheFolderAndEveryChild() = runTest {
        homeApp("a", x = 0)
        val f = folder(1, "a", "b", "c")
        val other = folder(2, "d", "e")

        repo.removeFolder(f)

        assertThat(dao.getById(f)).isNull()
        assertThat(dao.getAll().none { it.containerId == f }).isTrue()
        assertThat(homeKeys()).containsExactly("a")
        assertThat(dao.getContainerOrdered(other)).hasSize(2)
    }

    @Test
    fun removeFolder_isANoOpForAMissingFolderOrAnotherRow() = runTest {
        val app = homeApp("a", x = 0)

        repo.removeFolder(999L)
        repo.removeFolder(app)

        assertThat(homeKeys()).containsExactly("a")
    }

    // --- Uninstalled widget providers -----------------------------------------------------------

    private suspend fun widget(provider: String, x: Int, boundId: Int?) = dao.insert(
        HomeItemEntity(page = 1, cellX = x, cellY = 0, appWidgetId = boundId, widgetProvider = provider),
    )

    @Test
    fun packageRemoval_deletesTheProvidersBoundWidgetsAndPlaceholders() = runTest {
        val bound = widget("w/w.Big", x = 0, boundId = 7)
        val placeholder = widget("w/w.Small", x = 1, boundId = null)
        val other = widget("x/x.Clock", x = 2, boundId = 8)
        val app = homeApp("w", x = 0)

        repo.removeAppRowsForPackage("w", userSerial = 0L)

        assertThat(dao.getAll().map { it.id }).containsExactly(other)
        assertThat(listOf(bound, placeholder, app).none { dao.getById(it) != null }).isTrue()
    }

    @Test
    fun packageRemoval_inAnotherProfile_keepsTheLaunchersWidgets() = runTest {
        // Widgets are bound in the launcher's own profile; a work copy of the app going away
        // must not take them along.
        val bound = widget("w/w.Big", x = 0, boundId = 7)

        repo.removeAppRowsForPackage("w", userSerial = 10L)
        resolver.ownSerial = null
        repo.removeAppRowsForPackage("w", userSerial = 0L)

        assertThat(dao.getById(bound)).isNotNull()
    }

    // --- Removing a page that looks empty --------------------------------------------------------

    @Test
    fun purgePage_keepsAPageWhoseAppsAreOnlyHiddenForNow() = runTest {
        // A paused work profile's icons don't render, so the page looks empty; deleting them would
        // lose the user's layout the moment the profile is switched back on.
        dao.insert(HomeItemEntity(packageName = "work", className = "work.Main", userSerial = 10, page = 1, cellX = 0, cellY = 0))
        homeApp("b", x = 0).also { dao.moveById(it, HOME, 2, 0, 0) }
        resolver.unavailable += "work"

        assertThat(repo.removeEmptyPage(1, purge = true)).isFalse()

        assertThat(dao.getContainer(HOME).map { it.packageName to it.page }).containsExactly("work" to 1, "b" to 2)
    }

    @Test
    fun purgePage_keepsAPageWhoseFolderHoldsAppsHiddenForNow() = runTest {
        val f = folder(0, "sd", "other")
        dao.moveById(f, HOME, 1, 0, 0)
        resolver.unavailable += "sd"

        assertThat(repo.removeEmptyPage(1, purge = true)).isFalse()
        assertThat(dao.getContainerOrdered(f)).hasSize(2)
    }

    @Test
    fun purgePage_keepsAPageWhoseShortcutsTheSystemHasNotConfirmedGone() = runTest {
        // While the launcher is not the default home the system answers no shortcut query, so a
        // page of pinned shortcuts looks empty; the rows go only when the system says they are gone.
        shortcut("com.chat", "mia", x = 0).also { dao.moveById(it, HOME, 1, 0, 0) }
        homeApp("b", x = 0).also { dao.moveById(it, HOME, 2, 0, 0) }

        assertThat(repo.removeEmptyPage(1, purge = true)).isFalse()
        assertThat(dao.getContainer(HOME).map { it.shortcutId to it.page }).containsExactly("mia" to 1, null to 2)

        resolver.missing["com.chat"] = setOf("mia")
        assertThat(repo.removeEmptyPage(1, purge = true)).isTrue()
        assertThat(dao.getContainer(HOME).map { it.packageName to it.page }).containsExactly("b" to 1)
    }

    @Test
    fun purgePage_stillDeletesRowsThatCanNeverShow() = runTest {
        dao.insert(HomeItemEntity(packageName = "disabled", className = "d.Main", page = 1, cellX = 0, cellY = 0))
        homeApp("b", x = 0).also { dao.moveById(it, HOME, 2, 0, 0) }

        assertThat(repo.removeEmptyPage(1, purge = true)).isTrue()

        assertThat(dao.getContainer(HOME).map { it.packageName to it.page }).containsExactly("b" to 1)
    }

    @Test
    fun shortcutChange_dropsOnlyThatPackagesShortcutsTheSystemNoLongerHas() = runTest {
        shortcut("com.chat", "mia", x = 0)
        shortcut("com.chat", "gone", x = 1)
        shortcut("com.other", "gone", x = 2)
        resolver.missing["com.chat"] = setOf("gone")
        resolver.missing["com.other"] = setOf("gone")

        assertThat(repo.removeMissingShortcuts("com.chat", userSerial = 0L)).isEqualTo(1)

        assertThat(dao.getContainer(HOME).map { it.packageName to it.shortcutId })
            .containsExactly("com.chat" to "mia", "com.other" to "gone")
    }

    @Test
    fun shortcutChange_inAnotherProfile_keepsThisProfilesShortcut() = runTest {
        shortcut("com.chat", "gone", x = 0)
        dao.insert(HomeItemEntity(packageName = "com.chat", shortcutId = "gone", userSerial = 10L, page = 0, cellX = 1, cellY = 0))
        resolver.missing["com.chat"] = setOf("gone")

        repo.removeMissingShortcuts("com.chat", userSerial = 10L)

        assertThat(dao.getContainer(HOME).map { it.userSerial }).containsExactly(0L)
    }

    // --- A drop onto a folder that is gone ----------------------------------------------------

    @Test
    fun addToFolder_leavesTheIconOnHomeWhenTheFolderNoLongerExists() = runTest {
        // The folder dissolved (its other apps uninstalled) between the drag's start and the drop:
        // the app's row must not move into a container no folder row owns, where nothing shows it.
        val a = homeApp("a", x = 0)
        val f = folder(1, "b", "c")
        dao.deleteByContainers(listOf(f))
        dao.deleteById(f)

        repo.addToFolder(app("a"), f)

        assertThat(dao.getById(a)!!.containerId).isEqualTo(HOME)
    }
}
