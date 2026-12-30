package org.arkikeskus.launcher.feature.appdrawer

import android.app.Application
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import org.arkikeskus.launcher.data.HiddenAppsPassword
import org.arkikeskus.launcher.data.PasswordCheck
import org.arkikeskus.launcher.data.PasswordStatus
import org.arkikeskus.launcher.data.ProfileKind
import org.arkikeskus.launcher.data.ProfileSnapshot
import org.junit.After
import java.time.Duration
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * When the drawer has a Private tab, from the real view model over the real repositories: only on a phone
 * with a private space, and not while the space is locked and its entry is to stay hidden.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en")
class PrivateTabStateTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val own = ProfileSnapshot(0, ProfileKind.Own, badged = false, paused = false)
    private fun space(locked: Boolean) = ProfileSnapshot(12, ProfileKind.Private, badged = false, paused = locked)

    private lateinit var wiring: DrawerWiring
    private lateinit var viewModel: AppDrawerViewModel
    private val collector = CoroutineScope(Dispatchers.Main.immediate)

    /** The drawer of a phone with [profiles] and one personal app; [before] runs before the view model exists. */
    private fun drawer(
        vararg profiles: ProfileSnapshot,
        password: PasswordCheck = HiddenAppsPassword(context),
        before: suspend (DrawerWiring) -> Unit = {},
    ) {
        installFakeApp(context, "com.mail", "Mail")
        wiring = DrawerWiring(context, TestScope(), profiles.toList())
        whileTheMainLooperTurns { before(wiring) }
        viewModel = wiring.viewModel(password)
        collector.launch { viewModel.uiState.collect {} }
        // The stores answer from their own threads: the app list is there once they have.
        await("the app list") { it.apps.isNotEmpty() }
    }

    @After fun tearDown() {
        collector.cancel()
        wiring.clear(viewModel)
        wiring.close()
    }

    /** Lets the other threads answer and the main looper's own clock move on (the search waits 200 ms of it). */
    private fun idle(rounds: Int = 1) = repeat(rounds) {
        Thread.sleep(20)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
    }

    private fun await(what: String, condition: (AppDrawerUiState) -> Boolean): AppDrawerUiState {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition(viewModel.uiState.value)) {
            check(System.currentTimeMillis() < deadline) { "Timed out waiting for $what: tabs = ${viewModel.uiState.value.tabs}" }
            idle()
        }
        return viewModel.uiState.value
    }

    @Test fun aPhoneWithoutAPrivateSpaceHasOnlyThePersonalTab() {
        drawer(own)
        idle(rounds = 10)

        assertThat(viewModel.uiState.value.tabs).containsExactly(DrawerTab.Personal)
        assertThat(viewModel.uiState.value.privateSpace).isNull()
    }

    @Test fun aLockedPrivateSpaceHasItsTabAndItsPageIsTheLockedOne() {
        drawer(own, space(locked = true))

        val state = await("the Private tab") { DrawerTab.Private in it.tabs }

        assertThat(state.tabs).containsExactly(DrawerTab.Personal, DrawerTab.Private).inOrder()
        assertThat(state.privateSpace).isEqualTo(PrivateSpaceUi(locked = true))
        assertThat(state.privateApps).isEmpty()
    }

    @Test fun withHidingOnALockedSpaceHasNoTab() {
        drawer(own, space(locked = true)) { it.settingsRepository.setHidePrivateSpaceWhenLocked(true) }
        idle(rounds = 25)

        assertThat(viewModel.uiState.value.tabs).containsExactly(DrawerTab.Personal)
        assertThat(viewModel.uiState.value.privateSpace).isNull()
    }

    // The search.

    private val privateUser: UserHandle = UserHandle.getUserHandleForUid(12 * 100_000)

    /** The private profile is one the user manager answers for, with one app of its own, "com.vault". */
    private fun aPrivateApp() {
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.addUser(0, "Owner", 0)
        users.addProfile(0, 12, "Private", 0)
        installFakeApp(context, "com.vault", "Vault", privateUser)
    }

    private fun search(text: String): AppDrawerUiState {
        viewModel.onQueryChange(text)
        return await("the answer to '$text'") { it.query == text && !it.searchPending }
    }

    @Test fun shortRecordDoesNotBlockSearch() {
        val file = context.noBackupFilesDir.resolve("drawer-password")
        file.writeBytes(ByteArray(10))
        val passwords = HiddenAppsPassword(context)
        drawer(own, password = passwords)
        await("read attempted") { passwords.state.value.let { it.ready || it.set } }
        assertThat(passwords.state.value).isEqualTo(PasswordStatus(ready = true))
        assertThat(file.exists()).isFalse()
        assertThat(search("mail").apps.map { it.packageName }).contains("com.mail")
    }

    @Test fun failedReadBlocksSourcesAndRetriesOnOpening() {
        whileTheMainLooperTurns { HiddenAppsPassword(context).replace("Rose") }
        val unavailable = object : android.content.ContextWrapper(context) {
            @Volatile var fail = true
            override fun getNoBackupFilesDir(): java.io.File {
                if (fail) throw java.io.IOException()
                return super.getNoBackupFilesDir()
            }
        }
        val passwords = HiddenAppsPassword(unavailable)
        drawer(own, password = passwords)
        await("read attempted") { passwords.state.value.let { it.ready || it.set } }
        assertThat(passwords.state.value).isEqualTo(PasswordStatus(set = true))
        viewModel.onQueryChange("Rose")
        idle(6)
        assertThat(viewModel.uiState.value.searchPending).isTrue()
        assertThat(wiring.queries).isEmpty()
        viewModel.onDrawerClosed()
        unavailable.fail = false
        viewModel.onDrawerOpened()
        await("retry on opening") { passwords.state.value.ready }
        assertThat(passwords.state.value.set).isTrue()
        viewModel.onQueryChange("Rose")
        await("the reveal") { it.showingHidden }
        assertThat(wiring.queries).isEmpty()
    }

    private val gate = object : PasswordCheck {
        override val state = kotlinx.coroutines.flow.MutableStateFlow(PasswordStatus(ready = true, set = true))
        override suspend fun load() = Unit
        var hold: CompletableDeferred<Unit>? = null
        override suspend fun matches(text: String): Boolean {
            hold?.await()
            return text == "Rose"
        }
    }

    @Test fun aQueryDuringLoadWaitsForTheRecordEvenAcrossStop() {
        gate.state.value = PasswordStatus()
        drawer(own, password = gate)
        viewModel.onQueryChange("Rose")
        idle(6)
        assertThat(wiring.queries).isEmpty()
        assertThat(viewModel.uiState.value.searchPending).isTrue()
        viewModel.onDrawerStopped()
        assertThat(viewModel.uiState.value.query).isEqualTo("Rose")
        gate.state.value = PasswordStatus(ready = true, set = true)
        await("the reveal") { it.showingHidden }
        assertThat(wiring.queries).isEmpty()
    }

    @Test fun previousAnswerStaysWhenCheckEndsFirst() = keepAnswer(checkFirst = true)

    @Test fun previousAnswerStaysWhenDebounceEndsFirst() = keepAnswer(checkFirst = false)

    private fun keepAnswer(checkFirst: Boolean) {
        installFakeApp(context, "com.maps", "Maps")
        drawer(own, password = gate)
        val old = search("ma").apps
        assertThat(old.map { it.packageName }).containsAtLeast("com.maps", "com.mail")
        val check = CompletableDeferred<Unit>()
        gate.hold = check
        val source = CompletableDeferred<Unit>()
        wiring.searchGate = source
        fun stillPending() {
            val state = viewModel.uiState.value
            assertThat(state.query).isEqualTo("mai")
            assertThat(state.searchPending).isTrue()
            assertThat(state.apps).isEqualTo(old)
        }
        try {
            viewModel.onQueryChange("mai")
            idle()
            stillPending()
            if (!checkFirst) idle(5)
            stillPending()
            assertThat(wiring.queries).doesNotContain("mai")
            check.complete(Unit)
            idle()
            stillPending()
            await("the second search") { "mai" in wiring.queries }
            stillPending()
        } finally {
            check.complete(Unit)
            source.complete(Unit)
        }
        val answered = await("the new answer") { !it.searchPending }
        assertThat(answered.apps.map { it.packageName }).containsExactly("com.mail")
        viewModel.onQueryChange("Rose")
        val shown = await("the reveal") { it.showingHidden }
        assertThat(shown.query).isEmpty()
        assertThat(shown.apps).isEmpty()
        assertThat(wiring.queries).doesNotContain("Rose")
    }

    @Test fun listingDuringDebounceKeepsThePreviousAnswer() {
        drawer(own)
        val old = search("ma").apps
        assertThat(old).isNotEmpty()
        viewModel.onQueryChange("mai")
        installFakeApp(context, "com.maps", "Maps")
        wiring.reload()
        // Run posted work without advancing the clock that controls the 200 ms delay.
        val deadline = System.nanoTime() + 10_000_000_000L
        while (viewModel.uiState.value.listedApps.none { it.packageName == "com.maps" }) {
            check(System.nanoTime() < deadline) { "Listing did not arrive" }
            Thread.sleep(10)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val pending = viewModel.uiState.value
        assertThat(pending.searchPending).isTrue()
        assertThat(pending.apps).isEqualTo(old)
    }

    @Test fun privateRowStaysDuringACheckWithoutCallingASource() {
        drawer(own, space(locked = false), password = gate)
        await("the Private tab") { DrawerTab.Private in it.tabs }
        assertThat(search("private s").privateSpaceEntry).isTrue()
        val check = CompletableDeferred<Unit>()
        gate.hold = check
        try {
            viewModel.onQueryChange("private sp")
            idle(6)
            assertThat(wiring.queries).doesNotContain("private sp")
            assertThat(viewModel.uiState.value.privateSpaceEntry).isTrue()
        } finally {
            check.complete(Unit)
        }
    }

    @Test fun privateRowStaysWhileTheNextSearchStillOffersIt() {
        drawer(own, space(locked = false))
        await("the Private tab") { DrawerTab.Private in it.tabs }
        assertThat(search("private s").privateSpaceEntry).isTrue()
        val source = CompletableDeferred<Unit>()
        wiring.searchGate = source
        try {
            viewModel.onQueryChange("private sp")
            await("search waiting") { "private sp" in wiring.queries }
            assertThat(viewModel.uiState.value.searchPending).isTrue()
            assertThat(viewModel.uiState.value.privateSpaceEntry).isTrue()
            viewModel.onQueryChange("mail")
            assertThat(viewModel.uiState.value.privateSpaceEntry).isFalse()
        } finally {
            source.complete(Unit)
        }
    }

    @Test fun onlyClosingWithTextOrARevealChangesTheFieldSession() {
        drawer(own)
        val first = viewModel.uiState.value.fieldSession
        viewModel.onDrawerClosed()
        assertThat(viewModel.uiState.value.fieldSession).isEqualTo(first)
        viewModel.onQueryChange("mail")
        viewModel.onDrawerClosed()
        assertThat(viewModel.uiState.value.fieldSession).isNotEqualTo(first)
    }

    @Test fun revealedAppsComeFromTheSharedAlphabeticalListIncludingWorkButNeverPrivate() {
        aPrivateApp()
        val workUser = UserHandle.getUserHandleForUid(10 * 100_000)
        shadowOf(context.getSystemService(UserManager::class.java)).addProfile(0, 10, "Work", 0)
        installFakeApp(context, "com.agenda", "Agenda", workUser)
        installFakeApp(context, "com.zulu", "Zulu")
        val passwords = org.arkikeskus.launcher.data.HiddenAppsPassword(context)
        whileTheMainLooperTurns { passwords.replace("Rose") }
        drawer(own, space(locked = false), ProfileSnapshot(10, ProfileKind.Managed, badged = false, paused = false))
        val apps = await("work app") { it.workApps.isNotEmpty() && it.privateApps.isNotEmpty() }
        val hide = apps.workApps + apps.privateApps + apps.apps.filter { it.packageName == "com.zulu" }
        whileTheMainLooperTurns { hide.forEach { wiring.settingsRepository.setAppHidden(it.key, true) } }
        await("all three hidden") { it.hiddenApps.containsAll(hide.map { app -> app.key }) }
        viewModel.onQueryChange("Rose")
        val shown = await("the reveal") { it.showingHidden }
        assertThat(shown.apps.map { it.packageName }).containsExactly("com.agenda", "com.zulu").inOrder()
        assertThat(shown.workApps).isEmpty()
        assertThat(shown.privateResults).isEmpty()
        assertThat(wiring.queries).isEmpty()
    }

    @Test fun aSearchFindsAPrivateAppOnlyWhileTheSpaceIsUnlocked() {
        aPrivateApp()
        drawer(own, space(locked = false))
        await("the private app") { it.privateApps.isNotEmpty() }

        val found = search("vault")
        assertThat(found.privateResults.map { it.packageName }).containsExactly("com.vault")
        // Never among the other apps: those are started, dragged and counted the general way.
        assertThat(found.apps.map { it.packageName }).doesNotContain("com.vault")

        viewModel.setPrivateLocked(true)
        await("the lock") { it.privateSpace?.locked == true }
        val locked = search("vaul")
        assertThat(locked.privateResults).isEmpty()
        assertThat(locked.apps.map { it.packageName }).doesNotContain("com.vault")
    }

    @Test fun resultsOnScreenLoseThePrivateAppsTheMomentTheSpaceLocks() {
        aPrivateApp()
        drawer(own, space(locked = false))
        await("the private app") { it.privateApps.isNotEmpty() }
        assertThat(search("vault").privateResults.map { it.packageName }).containsExactly("com.vault")

        // The space locks while the results are on screen; nothing is typed.
        viewModel.setPrivateLocked(true)

        val state = await("the results without the private app") { it.privateSpace?.locked == true && it.privateResults.isEmpty() }
        assertThat(state.query).isEqualTo("vault")
        // And they come back when it is unlocked again, the query still standing.
        viewModel.setPrivateLocked(false)
        await("the private app found again") { it.privateResults.isNotEmpty() }
    }

    @Test fun theSpacesRowOnScreenGoesWhenAHiddenSpaceLocks() {
        drawer(own, space(locked = false)) { it.settingsRepository.setHidePrivateSpaceWhenLocked(true) }
        await("the Private tab") { DrawerTab.Private in it.tabs }
        // Unlocked, the first letters of the name are enough.
        assertThat(search("private sp").privateSpaceEntry).isTrue()

        viewModel.setPrivateLocked(true)

        // Locked and hidden, they are not: the row leaves the results that are on screen.
        val state = await("the row gone") { DrawerTab.Private !in it.tabs && !it.privateSpaceEntry }
        assertThat(state.query).isEqualTo("private sp")
    }

    @Test fun theSpacesRowLeavesAtOnceWhenAHiddenSpaceLocksWhateverTheSearchStillWaitsFor() {
        drawer(own, space(locked = false)) { it.settingsRepository.setHidePrivateSpaceWhenLocked(true) }
        await("the Private tab") { DrawerTab.Private in it.tabs }
        assertThat(search("private sp").privateSpaceEntry).isTrue()
        // From here on a slow source (contacts, say) holds every new answer back.
        val gate = CompletableDeferred<Unit>()
        wiring.searchGate = gate

        viewModel.setPrivateLocked(true)

        // The row is held against the space as it stands NOW: no search has to answer first.
        val state = await("the row gone") { DrawerTab.Private !in it.tabs && !it.privateSpaceEntry }
        assertThat(gate.isCompleted).isFalse()
        assertThat(state.query).isEqualTo("private sp")
        gate.complete(Unit)
    }

    @Test fun theSpacesOwnRowShowsItsTab() {
        drawer(own, space(locked = false))
        await("the Private tab") { DrawerTab.Private in it.tabs }
        assertThat(search("mail").privateSpaceEntry).isFalse()
        assertThat(search("private sp").privateSpaceEntry).isTrue()

        viewModel.openPrivateSpace()

        val state = await("the Private tab chosen") { it.query.isEmpty() && it.selectedTab == DrawerTab.Private }
        assertThat(state.privateSpaceEntry).isFalse()
        assertThat(wiring.quietModeRequests).isEmpty() // it was unlocked already
    }

    @Test fun aHiddenLockedSpaceIsReachedByItsWholeNameAndUnlocked() {
        drawer(own, space(locked = true)) { it.settingsRepository.setHidePrivateSpaceWhenLocked(true) }
        idle(rounds = 25)
        assertThat(viewModel.uiState.value.tabs).containsExactly(DrawerTab.Personal)
        // Its first letters give nothing away; the whole name is the way in.
        assertThat(search("private").privateSpaceEntry).isFalse()
        assertThat(search("private space").privateSpaceEntry).isTrue()

        viewModel.openPrivateSpace()

        // Android is asked to unlock; once it has, the tab exists and is the one shown, and the search has ended.
        // (The tab is read from the space as it stands, so it can be there a moment before the emptied query
        // has gone through the rest of the state: the two are waited for together.)
        val state = await("the Private tab") {
            it.query.isEmpty() && DrawerTab.Private in it.tabs && it.selectedTab == DrawerTab.Private
        }
        assertThat(wiring.quietModeRequests).containsExactly(12L to false)
        assertThat(state.privateSpace?.locked).isFalse()
        assertThat(state.privateSpaceEntry).isFalse()
    }

    @Test fun aWishForThePrivateTabIsGivenUpWhenTheDrawerCloses() {
        drawer(own, space(locked = true)) { it.settingsRepository.setHidePrivateSpaceWhenLocked(true) }
        idle(rounds = 25)
        // The unlock request is refused here (as when the user cancels Android's prompt): the wish stays open.
        wiring.refuseQuietMode = true
        search("private space")
        viewModel.openPrivateSpace()
        idle(rounds = 10)
        assertThat(viewModel.uiState.value.tabs).containsExactly(DrawerTab.Personal)

        viewModel.onDrawerClosed()
        // Unlocked later, some other way: the drawer does not jump to the tab on its own.
        wiring.refuseQuietMode = false
        viewModel.setPrivateLocked(false)
        val state = await("the Private tab") { DrawerTab.Private in it.tabs }
        idle(rounds = 10)
        assertThat(viewModel.uiState.value.selectedTab).isEqualTo(DrawerTab.Personal)
        assertThat(state.privateSpace?.locked).isFalse()
    }

    // The launcher leaves the screen and comes back.

    /** Nothing reads the state any more (the screen went dark, another app came up); five seconds later the
     *  state follows nothing and stands as it last was. */
    private fun leaveTheScreen() {
        collector.coroutineContext.cancelChildren()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
    }

    /** The space locks with nobody watching, as Android locks it when the screen goes dark. */
    private fun lockWhileAway() {
        viewModel.setPrivateLocked(true)
        val deadline = System.currentTimeMillis() + 10_000
        while (wiring.privateSpaceRepository.state.value?.locked != true) {
            check(System.currentTimeMillis() < deadline) { "The space did not lock" }
            idle()
        }
    }

    /** Back on screen: every state the screen is handed from here on, the first one included. */
    private fun returnToTheScreen(): List<AppDrawerUiState> {
        val seen = mutableListOf<AppDrawerUiState>()
        collector.launch { viewModel.uiState.collect { seen += it } }
        return seen
    }

    @Test fun resultsLeftOnScreenShowNothingOfASpaceThatLockedWhileTheLauncherWasAway() {
        aPrivateApp()
        drawer(own, space(locked = false))
        await("the private app") { it.privateApps.isNotEmpty() }
        assertThat(search("vault").privateResults.map { it.packageName }).containsExactly("com.vault")

        leaveTheScreen()
        lockWhileAway()
        // When the search answers again it has a slow source to wait for (the contacts, say).
        val gate = CompletableDeferred<Unit>()
        wiring.searchGate = gate

        // What is kept from before is what a returning screen is handed first: with nothing of the space in it.
        assertThat(viewModel.uiState.value.privateResults).isEmpty()
        assertThat(viewModel.uiState.value.privateApps).isEmpty()
        val seen = returnToTheScreen()
        idle(rounds = 10)

        assertThat(seen).isNotEmpty()
        assertThat(seen.flatMap { it.privateResults }).isEmpty()
        assertThat(seen.flatMap { it.privateApps }).isEmpty()
        assertThat(seen.map { it.privateSpace?.locked }.distinct()).containsExactly(true)
        // The rest is as it was left, and no search had to answer for this.
        assertThat(seen.first().query).isEqualTo("vault")
        assertThat(gate.isCompleted).isFalse()
        gate.complete(Unit)
    }

    @Test fun aHiddenSpaceThatLockedWhileTheLauncherWasAwayHasNoTabAndNoRowWhenItReturns() {
        drawer(own, space(locked = false)) { it.settingsRepository.setHidePrivateSpaceWhenLocked(true) }
        await("the Private tab") { DrawerTab.Private in it.tabs }
        viewModel.selectTab(DrawerTab.Private)
        assertThat(search("private sp").privateSpaceEntry).isTrue()

        leaveTheScreen()
        lockWhileAway()
        val gate = CompletableDeferred<Unit>()
        wiring.searchGate = gate

        val seen = returnToTheScreen()
        idle(rounds = 10)

        assertThat(seen).isNotEmpty()
        assertThat(seen.flatMap { it.tabs }).doesNotContain(DrawerTab.Private)
        assertThat(seen.map { it.selectedTab }.distinct()).containsExactly(DrawerTab.Personal)
        assertThat(seen.mapNotNull { it.privateSpace }).isEmpty()
        assertThat(seen.any { it.privateSpaceEntry }).isFalse()
        assertThat(gate.isCompleted).isFalse()
        gate.complete(Unit)
    }

    @Test fun aSpaceThatLocksJustAfterTheReturnTakesItsAppsOffWhateverTheSearchStillWaitsFor() {
        aPrivateApp()
        drawer(own, space(locked = false))
        await("the private app") { it.privateApps.isNotEmpty() }
        assertThat(search("vault").privateResults.map { it.packageName }).containsExactly("com.vault")

        leaveTheScreen()
        val gate = CompletableDeferred<Unit>()
        wiring.searchGate = gate
        val seen = returnToTheScreen()
        idle(rounds = 10)
        // Still unlocked: the results that were kept stand while the search answers again.
        assertThat(seen.last().privateResults.map { it.packageName }).containsExactly("com.vault")

        // It locks before the search has answered: nothing in the kept state has moved yet.
        viewModel.setPrivateLocked(true)

        val state = await("the results without the private app") { it.privateSpace?.locked == true && it.privateResults.isEmpty() }
        assertThat(state.privateApps).isEmpty()
        idle(rounds = 5)
        assertThat(seen.last().privateResults).isEmpty()
        assertThat(seen.last().privateApps).isEmpty()
        assertThat(gate.isCompleted).isFalse()
        gate.complete(Unit)
    }

    @Test fun anUnlockedSpaceHasItsTabEvenWithHidingOn() {
        drawer(own, space(locked = false)) { it.settingsRepository.setHidePrivateSpaceWhenLocked(true) }

        val state = await("the Private tab") { DrawerTab.Private in it.tabs }

        assertThat(state.privateSpace).isEqualTo(PrivateSpaceUi(locked = false))
    }
}
