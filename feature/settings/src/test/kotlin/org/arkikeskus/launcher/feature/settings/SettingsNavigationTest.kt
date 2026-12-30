package org.arkikeskus.launcher.feature.settings

import android.Manifest
import android.app.Application
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.google.common.truth.Truth.assertThat
import org.arkikeskus.launcher.model.LauncherSettings
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Settings is a short main page of categories, each opening a page of its own. Back leaves a sub-screen for the page
 * it was opened from, a page for the main page, and the main page for wherever Settings was opened from.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en")
class SettingsNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before fun nothingRemembered() = SettingsScrollMemory.clear()
    private val res = RuntimeEnvironment.getApplication().resources
    private var passwords = org.arkikeskus.launcher.data.HiddenAppsPassword(RuntimeEnvironment.getApplication())
    private val recorded = RecordedActions()

    private fun show(settings: LauncherSettings = LauncherSettings(), openPage: String? = null) {
        compose.setContent {
            SettingsContent(
                s = settings,
                lists = SettingsLists(passwords = passwords),
                actions = recorded.actions,
                blurAvailability = BlurAvailability.AVAILABLE,
                openPage = openPage,
                backupScreen = { onBack ->
                    BackHandler(onBack = onBack)
                    Box(Modifier.testTag("backup-screen"))
                },
            )
        }
        compose.waitForIdle()
    }

    private fun tagged(prefix: String) = SemanticsMatcher("has a tag starting with $prefix") {
        it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
    }

    private fun tags(prefix: String): List<String> =
        compose.onAllNodes(tagged(prefix), useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag] }

    private fun open(category: SettingsCategory) {
        compose.onNodeWithTag(categoryTag(category.key)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun systemBack() {
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertOnMainPage() {
        compose.onNodeWithText(res.getString(R.string.settings_title)).assertExists()
        assertThat(tags("category-")).hasSize(SettingsCategory.entries.size)
    }

    @Test fun theMainPageListsTheCategoriesInOrder() {
        show()
        assertThat(tags("category-")).containsExactlyElementsIn(SettingsCategory.entries.map { categoryTag(it.key) }).inOrder()
        assertThat(SettingsCategory.entries.map { it.key }).containsExactly(
            "appearance", "profiles", "home", "dock", "drawer", "folders", "widgets", "icons", "gestures", "bars", "notifications",
            "sounds", "screensaver",
            "permissions", "backup", "about",
        ).inOrder()
    }

    @Test fun aCategoryRowIsOneButtonNamingItsTitleAndSummary() {
        show()
        for (category in SettingsCategory.entries) {
            val node = compose.onNodeWithTag(categoryTag(category.key)).fetchSemanticsNode()
            val text = node.config[SemanticsProperties.Text].joinToString(" ") { it.text }
            assertThat(text).contains(res.getString(category.title))
            assertThat(text).contains(res.getString(category.summary))
            assertThat(node.config[SemanticsProperties.Role]).isEqualTo(Role.Button)
        }
    }

    @Test fun theMainPageHoldsOnlyTheDefaultLauncherRowAndTheSupportBlock() {
        show()
        assertThat(tags("setting-")).containsExactly(settingTag("T2"), settingTag("E1")).inOrder()
        // The folding sections of the long page are gone.
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)).assertDoesNotExist()
    }

    @Test fun aCategoryOpensItsPageUnderItsName() {
        show()
        open(SettingsCategory.DOCK)
        compose.onNode(hasText(res.getString(R.string.settings_dock)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assertIsDisplayed()
        assertThat(tags("category-")).isEmpty()
        assertThat(tags("setting-")).containsExactlyElementsIn(listOf("D1", "D2", "D3", "D4", "D5", "D6", "D7", "D8").map(::settingTag)).inOrder()
    }

    @Test fun eitherTheSearchFieldOrTheFrequentCardEnablesTheirPositionSwitch() {
        val settings = androidx.compose.runtime.mutableStateOf(LauncherSettings())
        compose.setContent {
            androidx.compose.foundation.layout.Column {
                DrawerRows(settings.value, SettingsLists(), recorded.actions, BlurAvailability.AVAILABLE) {}
            }
        }
        val row = compose.onNode(isToggleable() and hasAnyAncestor(hasTestTag(settingTag("A23"))), useUnmergedTree = true)
        for (search in listOf(false, true)) for (frequent in listOf(false, true)) {
            compose.runOnIdle { settings.value = settings.value.copy(showDrawerSearch = search, showFrequentApps = frequent) }
            if (search || frequent) row.assertIsEnabled() else row.assertIsNotEnabled()
        }
    }

    private fun assertOnPageNamed(title: Int) {
        compose.onNode(hasText(res.getString(title)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assertIsDisplayed()
        assertThat(tags("category-")).isEmpty()
    }

    // Android's screensaver choice opens Settings straight on the screensaver's page (its gear).

    @Test fun openedOnAPageSettingsShowsItAndBackLeavesForTheMainPage() {
        show(openPage = SETTINGS_PAGE_SCREENSAVER)
        assertOnPageNamed(R.string.settings_cat_screensaver)

        systemBack()

        assertOnMainPage()
        assertThat(compose.activity.isFinishing).isFalse()
    }

    @Test fun managingProfilesFromHomeOpensTheProfilesPage() {
        show(openPage = SETTINGS_PAGE_PROFILES)
        assertOnPageNamed(R.string.settings_cat_profiles)
    }

    @Test fun anUnknownPageToOpenCountsAsTheMainPage() {
        show(openPage = "no-such-page")
        assertOnMainPage()
    }

    @Test fun thePageToOpenWinsOverThePlaceSettingsWasLeftAt() {
        SettingsScrollMemory.remember("dock", 0, android.os.SystemClock.elapsedRealtime())
        show(openPage = SETTINGS_PAGE_SCREENSAVER)
        assertOnPageNamed(R.string.settings_cat_screensaver)
    }

    @Test fun systemBackReturnsFromAPageToTheMainPage() {
        show()
        open(SettingsCategory.ICONS)
        systemBack()
        assertOnMainPage()
        assertThat(compose.activity.isFinishing).isFalse()
    }

    @Test fun thePagesBackArrowReturnsToTheMainPage() {
        show()
        open(SettingsCategory.GESTURES)
        compose.onNodeWithContentDescription(res.getString(R.string.settings_back)).performClick()
        compose.waitForIdle()
        assertOnMainPage()
    }

    @Test fun backOnTheMainPageLeavesSettings() {
        show()
        systemBack()
        assertThat(compose.activity.isFinishing).isTrue()
    }

    @Test fun theBackupPageHasOneHeadingAndItsArrowReturnsToSettings() {
        show()
        open(SettingsCategory.BACKUP)
        val title = res.getString(SettingsCategory.BACKUP.title)
        val heading = hasText(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        compose.onNode(heading).assertIsDisplayed()
        compose.onNodeWithContentDescription(res.getString(R.string.settings_back)).performClick()
        assertOnMainPage()
    }

    @Test fun theBackupCategoryOpensTheBackupScreenItselfAndBackReturns() {
        show()
        open(SettingsCategory.BACKUP)
        compose.onNodeWithTag("backup-screen").assertExists()
        assertThat(tags("setting-")).isEmpty()
        systemBack()
        assertOnMainPage()
    }

    @Test fun aSubScreenReturnsToThePageItWasOpenedFrom() {
        show()
        open(SettingsCategory.DRAWER)
        compose.onNodeWithTag(settingTag("A17")).performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(tags("setting-")).isEmpty()
        compose.onNodeWithText(res.getString(R.string.settings_hidden_apps)).assertExists()
        systemBack()
        compose.onNodeWithTag(settingTag("A17")).assertExists()
        compose.onNode(hasText(res.getString(R.string.settings_drawer)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assertExists()
        systemBack()
        assertOnMainPage()
    }

    @Test fun theDrawerFoldersSubScreenReturnsToTheFoldersPage() {
        show()
        open(SettingsCategory.FOLDERS)
        compose.onNodeWithTag(settingTag("A18")).performScrollTo().performClick()
        compose.waitForIdle()
        assertThat(tags("setting-")).isEmpty()
        systemBack()
        compose.onNodeWithTag(settingTag("A18")).assertExists()
    }

    @Test fun aRowOnAPageStillReportsThroughTheActions() {
        show(LauncherSettings(dockEnabled = true))
        open(SettingsCategory.DOCK)
        compose.onNode(androidx.compose.ui.test.isToggleable() and androidx.compose.ui.test.hasAnyAncestor(hasTestTag(settingTag("D1"))))
            .performClick()
        compose.waitForIdle()
        assertThat(recorded.calls).containsExactly("setDockEnabled" to listOf(false))
    }

    @Test fun aPermissionGrantedInTheSystemSettingsShowsWhenThePageComesBack() {
        show()
        open(SettingsCategory.PERMISSIONS)
        val calendar = hasTestTag(settingTag("P2"))
        compose.onNode(calendar and hasAnyDescendant(hasText(res.getString(R.string.settings_permission_not_granted))), useUnmergedTree = true)
            .assertExists()
        // The system settings come on top, the permission is granted there, and the user returns.
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.READ_CALENDAR)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.onNode(calendar and hasAnyDescendant(hasText(res.getString(R.string.settings_permission_granted))), useUnmergedTree = true)
            .assertExists()
    }

    @Test fun leavingSettingsNotesThePageThatWasOpen() {
        show()
        open(SettingsCategory.DOCK)
        // HOME or another app comes on top.
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertThat(SettingsScrollMemory.restore(SystemClock.elapsedRealtime()).page).isEqualTo("dock")
    }

    @Test fun leavingFromTheMainPageNotesTheMainPage() {
        show()
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertThat(SettingsScrollMemory.restore(SystemClock.elapsedRealtime()).page).isNull()
    }

    @Test fun reopenedSoonSettingsStartsOnThePageThatWasOpen() {
        SettingsScrollMemory.remember(page = "icons", offset = 0, now = SystemClock.elapsedRealtime())
        show()
        compose.onNode(hasText(res.getString(R.string.settings_icons)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            .assertExists()
        assertThat(tags("category-")).isEmpty()
        // And Back still leads to the main page.
        systemBack()
        assertOnMainPage()
    }

    @Test fun reopenedLaterSettingsStartsOnTheMainPage() {
        SettingsScrollMemory.remember(
            page = "icons", offset = 0, now = SystemClock.elapsedRealtime() - SettingsScrollMemory.WINDOW_MS - 1,
        )
        show()
        assertOnMainPage()
    }

    @Test fun aRememberedPageThisVersionDoesNotKnowIsTheMainPage() {
        SettingsScrollMemory.remember(page = "nonsense", offset = 40, now = SystemClock.elapsedRealtime())
        show()
        assertOnMainPage()
    }

    @Test fun anUnknownPageKeyIsTheMainPage() {
        assertThat(SettingsCategory.fromKey("nonsense")).isNull()
        assertThat(SettingsCategory.fromKey(null)).isNull()
        assertThat(SettingsCategory.fromKey("dock")).isEqualTo(SettingsCategory.DOCK)
    }

    @Test fun drawerChoicesAreSearchable() {
        for ((text, id) in listOf("keyboard" to "A26", "Newly installed" to "A7", "Rows in the apps card" to "A27", "Password for hidden apps" to "A28")) {
            assertThat(searchSettings(text, searchableSettings(res)).map { it.setting.id }).contains(id)
        }
    }

    private fun openPassword() {
        show()
        open(SettingsCategory.DRAWER)
        tapPassword()
    }

    private fun tapPassword() {
        compose.waitUntil(10_000) { passwords.state.value.ready }
        compose.onNodeWithText("Password for hidden apps").performScrollTo().performClick()
    }

    private fun save(first: String, second: String) {
        val fields = compose.onAllNodes(hasSetTextAction())
        for ((index, text) in listOf(first, second).withIndex()) {
            assertThat(fields[index].fetchSemanticsNode().config.contains(SemanticsProperties.Password)).isTrue()
            fields[index].performTextReplacement(text)
        }
        compose.onNodeWithText("Save").performClick()
    }

    @Test fun passwordErrorIsAnnouncedPolitely() {
        openPassword()
        save("abc", "abc")
        val error = compose.onNodeWithText("At least 4 characters.", useUnmergedTree = true)
        assertThat(error.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
            .isEqualTo(androidx.compose.ui.semantics.LiveRegionMode.Polite)
    }

    @Test fun passwordDialogKeepsBothFieldsOutOfSavedState() {
        val registry = androidx.compose.runtime.saveable.SaveableStateRegistry(null) { true }
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.runtime.saveable.LocalSaveableStateRegistry provides registry,
            ) { HiddenPasswordRow(passwords) }
        }
        compose.waitUntil(10_000) { passwords.state.value.ready }
        compose.onNodeWithText("Password for hidden apps").performClick()
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("first entry")
        fields[1].performTextReplacement("second entry")
        val saved = compose.runOnIdle { registry.performSave().values.flatten() }
        assertThat(saved.map { (it as? androidx.compose.runtime.State<*>)?.value ?: it })
            .containsNoneOf("first entry", "second entry")
    }

    @Test fun passwordDialogHasTheEditorMargin() {
        openPassword()
        val title = compose.onNode(hasText("Password for hidden apps") and
            hasAnyAncestor(androidx.compose.ui.test.isDialog())).fetchSemanticsNode()
        // 24 dp outside the surface, then the dialog's own 24 dp.
        assertThat(title.boundsInRoot.left).isWithin(1f).of(with(compose.density) { 48.dp.toPx() })
    }

    @Test fun passwordFieldsAskForAPasswordKeyboard() {
        openPassword()
        for (i in 0..1) {
            compose.onAllNodes(hasSetTextAction())[i].performClick()
            compose.runOnIdle {
                val host = android.view.inspector.WindowInspector.getGlobalWindowViews()
                    .mapNotNull { it.findFocus() }.last { it.onCheckIsTextEditor() }
                val info = android.view.inputmethod.EditorInfo()
                assertThat(host.onCreateInputConnection(info)).isNotNull()
                assertThat(info.inputType and android.text.InputType.TYPE_MASK_VARIATION)
                    .isEqualTo(android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
            }
        }
    }

    @Test fun passwordWriteFailureKeepsTheDialogAndRestoresReadiness() {
        val release = java.util.concurrent.CountDownLatch(1)
        val store = object : android.content.ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Volatile var fail = false
            override fun getNoBackupFilesDir(): java.io.File {
                if (fail) {
                    release.await()
                    throw java.io.IOException()
                }
                return super.getNoBackupFilesDir()
            }
        }
        passwords = org.arkikeskus.launcher.data.HiddenAppsPassword(store)
        openPassword()
        store.fail = true
        try {
            save("Rose", "Rose")
            compose.waitUntil(10_000) { !passwords.state.value.ready }
            compose.runOnIdle {
                val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog() as androidx.activity.ComponentDialog
                dialog.onBackPressedDispatcher.onBackPressed()
            }
            compose.onNodeWithText("Save").assertExists()
        } finally {
            release.countDown()
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("The change could not be saved. Nothing was changed.").fetchSemanticsNodes().isNotEmpty()
        }
        assertThat(passwords.state.value.ready).isTrue()
        assertThat(passwords.state.value.set).isFalse()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Save").assertDoesNotExist()
    }

    @Test fun passwordCountsCodePointsAndRejectsAnOversizedPaste() {
        openPassword()
        compose.onNodeWithText("Remove password").assertDoesNotExist()
        save("  abc ", "abc")
        compose.onNodeWithText("At least 4 characters.").assertExists()
        save("abcD", "abcd")
        compose.onNodeWithText("The passwords do not match.").assertExists()
        save("😀".repeat(3), "😀".repeat(3))
        compose.onNodeWithText("At least 4 characters.").assertExists()
        save("a".repeat(65), "a".repeat(65))
        compose.onNodeWithText("Save").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Password set", substring = true).assertDoesNotExist()
    }

    @Test fun passwordCanBeSetChangedAndRemovedWithoutTheOldOne() {
        openPassword()
        fun waitForSave() = compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Save").fetchSemanticsNodes().isEmpty()
        }
        save("  Rose ", "Rose")
        waitForSave()
        compose.onNodeWithText("Password set", substring = true).assertExists()
        tapPassword()
        val maximum = "😀".repeat(64)
        save(maximum, maximum)
        waitForSave()
        assertThat(passwords.state.value.revision).isEqualTo(2L)
        tapPassword()
        compose.onNodeWithText("Remove password").performClick()
        waitForSave()
        compose.onNodeWithText("Password set", substring = true).assertDoesNotExist()
        assertThat(passwords.state.value.set).isFalse()
    }

    @Test fun drawerChoicesFollowTheirParents() {
        val settings = androidx.compose.runtime.mutableStateOf(LauncherSettings(showDrawerSearch = false))
        compose.setContent {
            androidx.compose.foundation.layout.Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                DrawerRows(settings.value, SettingsLists(), recorded.actions, BlurAvailability.AVAILABLE) {}
            }
        }
        val keyboard = compose.onNode(isToggleable() and hasAnyAncestor(hasTestTag(settingTag("A26"))), useUnmergedTree = true)
        keyboard.assertIsNotEnabled()
        compose.onNodeWithText("Rows in the apps card").assertIsNotEnabled()
        compose.onNodeWithText("Apps card").performScrollTo().performClick()
        compose.onNodeWithText("Newly installed").performClick()
        assertThat(recorded.calls.last().first).isEqualTo("setAppsCard")
        compose.runOnIdle { settings.value = LauncherSettings(showDrawerSearch = true, showFrequentApps = true) }
        keyboard.assertIsEnabled()
        compose.onNodeWithText("Rows in the apps card").assertIsEnabled().performScrollTo().performClick()
        compose.onNodeWithText("2").performClick()
        assertThat(recorded.calls.last().first).isEqualTo("setTwoAppRows")
    }

}
