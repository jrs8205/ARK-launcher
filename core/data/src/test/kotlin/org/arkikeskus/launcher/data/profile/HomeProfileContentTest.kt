package org.arkikeskus.launcher.data.profile

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.arkikeskus.launcher.data.HomeFolderIcons
import org.arkikeskus.launcher.data.HomeLayout
import org.arkikeskus.launcher.data.SettingsRepository
import org.arkikeskus.launcher.data.local.HomeItemEntity
import org.arkikeskus.launcher.model.CustomIcon
import org.arkikeskus.launcher.model.LauncherSettings
import org.junit.Test

/**
 * A switch of the home profile reaches a screen as one change. The settings, the layout rows and the folders'
 * own icons are three stores that each learn of the switch at their own moment; a screen must never be handed
 * the rows of one profile with the settings or the icons of another.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeProfileContentTest {
    private fun settings(profile: Long, columns: Int = 4) = LauncherSettings(homeProfileId = profile, homeColumns = columns)

    private fun layout(profile: Long, vararg packages: String) = HomeLayout(
        profile,
        packages.mapIndexed { i, pkg -> HomeItemEntity(packageName = pkg, className = "Main", page = 0, cellX = i, cellY = 0) },
    )

    /** The folders' icons of [profile] and, read with them, its one app drawer folder (named after the profile). */
    private fun icons(profile: Long, vararg keys: String) = HomeFolderIcons(
        profile,
        keys.associateWith { CustomIcon.FromPack("com.pack", it) },
        listOf(org.arkikeskus.launcher.data.DrawerFolder(1, "of $profile", emptyList())),
    )

    private val settingsFlow = MutableStateFlow(settings(1))
    private val layoutFlow = MutableStateFlow(layout(1, "com.mail"))
    private val iconsFlow = MutableStateFlow(icons(1, "home:7"))

    /** Everything a screen is handed from here on. */
    private fun TestScope.handedOver(): List<HomeProfileContent> {
        val seen = ArrayList<HomeProfileContent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            homeProfileContent(settingsFlow, layoutFlow, iconsFlow).collect { seen += it }
        }
        return seen
    }

    @Test fun aSwitchArrivesAsOneChangeWhicheverStoreLearnsOfItFirst() = runTest {
        val toSecond = listOf<() -> Unit>(
            { settingsFlow.value = settings(2, columns = 5) },
            { layoutFlow.value = layout(2, "com.maps") },
            { iconsFlow.value = icons(2, "home:9") },
        )
        val orders = listOf(listOf(0, 1, 2), listOf(0, 2, 1), listOf(1, 0, 2), listOf(1, 2, 0), listOf(2, 0, 1), listOf(2, 1, 0))
        for (order in orders) {
            settingsFlow.value = settings(1)
            layoutFlow.value = layout(1, "com.mail")
            iconsFlow.value = icons(1, "home:7")
            val seen = handedOver()

            order.forEach { toSecond[it]() }

            assertWithMessage("order $order").that(seen).containsExactly(
                // Each with its own profile's app drawer folder, which is read with the icons.
                HomeProfileContent(settings(1), layout(1, "com.mail"), icons(1, "home:7").icons, icons(1).drawerFolders),
                HomeProfileContent(settings(2, columns = 5), layout(2, "com.maps"), icons(2, "home:9").icons, icons(2).drawerFolders),
            ).inOrder()
        }
    }

    // Like a main looper: posts from outside wait in order, continuations on it run immediately.
    private class Reader : CoroutineDispatcher() {
        private val posted = ArrayDeque<Runnable>()
        private var reading = false
        override fun isDispatchNeeded(context: CoroutineContext) = !reading
        override fun dispatch(context: CoroutineContext, block: Runnable) { posted.addLast(block) }

        fun next() {
            reading = true
            try { posted.removeFirst().run() } finally { reading = false }
        }

        fun drain() { while (posted.isNotEmpty()) next() }
    }

    private enum class Part { Settings, Layout, Icons }

    @Test fun settingsReadingBeforeCommitStillGetTheSwitch() = earlyRead(Part.Settings)
    @Test fun layoutReadingBeforeCommitStillGetsTheSwitch() = earlyRead(Part.Layout)
    @Test fun iconsReadingBeforeCommitStillGetTheSwitch() = earlyRead(Part.Icons)

    private fun earlyRead(early: Part) = runTest {
        val main = CountingStore()
        val files = FakeHomeProfileFiles()
        val view = ProfiledPreferences(main, files)
        val store = HomeProfileStore(main, view, files)
        val repository = SettingsRepository(view, view)
        val reader = Reader()
        val ids = mutableMapOf<Part, Long>()
        val seen = mutableListOf<Long>()

        fun <T> Flow<T>.watch(part: Part, id: (T) -> Long): Flow<T> =
            (if (part == early) flowOn(reader) else this).onEach { ids[part] = id(it) }

        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            homeProfileContent(
                repository.settings.watch(Part.Settings) { it.homeProfileId },
                store.id.map { layout(it) }.watch(Part.Layout) { it.profileId },
                repository.folderIconsOfProfile.watch(Part.Icons) { it.homeProfileId },
            ).map { it.homeProfileId }.distinctUntilChanged().collect { seen.add(it) }
        }
        try {
            reader.drain()
            assertThat(seen).containsExactly(1L)
            // Creating Work queues a file read. Run it when the switch has published its
            // cached target but has not returned yet. Leave the switch notifications queued.
            val work = checkNotNull(store.create("Work", null))
            main.afterWrite = { cached ->
                assertThat(ProfiledPreferences.activeId(cached)).isEqualTo(work.id)
                reader.next()
                assertThat(ids.values.toSet()).containsExactly(1L)
                assertThat(seen).containsExactly(1L)
            }
            store.setActive(work.id)
            reader.drain()
            assertWithMessage("Last profile per input: %s", ids).that(ids.values.toSet()).containsExactly(work.id)
            assertThat(seen).containsExactly(1L, work.id).inOrder()
        } finally {
            collector.cancel()
            reader.drain()
        }
    }

    @Test fun aChangeInsideTheProfileIsHandedOverAtOnce() = runTest {
        val seen = handedOver()

        layoutFlow.value = layout(1, "com.mail", "com.maps")
        settingsFlow.value = settings(1, columns = 6)
        iconsFlow.value = icons(1, "home:7", "home:8")

        assertThat(seen.map { it.layout.items.size }).containsExactly(1, 2, 2, 2).inOrder()
        assertThat(seen.last().settings.homeColumns).isEqualTo(6)
        assertThat(seen.last().folderIcons.keys).containsExactly("home:7", "home:8")
    }

    @Test fun anEmptyProfileIsStillHandedOver() = runTest {
        val seen = handedOver()

        settingsFlow.value = settings(2)
        iconsFlow.value = icons(2)
        layoutFlow.value = layout(2)

        assertThat(seen.last().homeProfileId).isEqualTo(2L)
        assertThat(seen.last().layout.items).isEmpty()
    }
}
