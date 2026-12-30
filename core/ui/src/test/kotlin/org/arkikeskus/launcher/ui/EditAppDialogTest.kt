package org.arkikeskus.launcher.ui

import android.app.Application
import android.net.Uri
import android.os.Process
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import com.google.common.truth.Truth.assertThat
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.CustomIcon
import org.arkikeskus.launcher.model.IconChoices
import org.arkikeskus.launcher.model.IconPackChoice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * "Edit" on an app, as in Lawnchair and Nova Launcher: the dialog shows the app's icon and name; a
 * tap on the icon opens the picker — the original icon, a gallery picture, or an icon from an
 * installed pack with the pack's own match first.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en")
class EditAppDialogTest {
    @get:Rule val compose = createComposeRule()

    private val res = RuntimeEnvironment.getApplication().resources
    private val app = AppItem("com.android.chrome", "Main", Process.myUserHandle(), 0L, "Chrome")
    private val saved = mutableListOf<Pair<String?, CustomIcon?>>()
    private var resets = 0
    private var dismissed = 0

    private val choices = object : IconChoices {
        val discarded = mutableListOf<CustomIcon>()
        override fun packs() = listOf(IconPackChoice("com.example.pack", "Example Icons"))
        override fun icons(pack: String) = listOf("calculator", "google_chrome", "google_maps")
        override fun suggestion(pack: String, app: AppItem) = "google_chrome".takeIf { app.packageName == "com.android.chrome" }
        override fun importImage(uri: Uri): CustomIcon? = CustomIcon.FromFile("imported.png")
        override fun discard(icon: CustomIcon) {
            discarded += icon
        }
    }

    /** The system's photo picker, answering at once with one picture. */
    private val photoPicker = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                dispatchResult(requestCode, Uri.parse("content://media/picker/0/photo/1"))
            }
        }
    }

    /** [open] is the caller's own state: false takes the dialog away from outside, as HOME does. */
    private fun show(target: AppItem = app, background: CoroutineDispatcher = Dispatchers.Unconfined, open: () -> Boolean = { true }) {
        compose.setContent {
            CompositionLocalProvider(
                LocalIconChoices provides choices,
                LocalActivityResultRegistryOwner provides photoPicker,
                // What the picker reads is read at once, on this thread: no test here waits on another one.
                LocalBackgroundDispatcher provides background,
            ) {
                if (open()) {
                    EditAppDialog(
                        app = target,
                        onSave = { name, icon -> saved += name to icon },
                        onReset = { resets++ },
                        onDismiss = { dismissed++ },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int) = res.getString(id)

    private fun openPicker() {
        compose.onNodeWithContentDescription(text(R.string.icon_change)).performClick()
        compose.waitForIdle()
    }

    private fun pickFromGallery() {
        openPicker()
        compose.onNodeWithText(text(R.string.icon_from_gallery)).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text(R.string.icon_from_gallery)).fetchSemanticsNodes().isEmpty() }
    }

    /** A gallery picture picked but never saved — the dialog closed from outside, by HOME say — goes
     *  with the dialog instead of staying on the phone unused. */
    @Test fun aPictureLeftUnsavedGoesWithTheDialog() {
        var open by mutableStateOf(true)
        show { open }
        pickFromGallery()

        open = false
        compose.waitForIdle()

        assertThat(choices.discarded).containsExactly(CustomIcon.FromFile("imported.png"))
    }

    @Test fun aSavedPictureStaysWhenTheDialogGoes() {
        var open by mutableStateOf(true)
        show { open }
        pickFromGallery()

        compose.onNodeWithText(text(R.string.rename_save)).performClick()
        open = false
        compose.waitForIdle()

        assertThat(saved).containsExactly(null to CustomIcon.FromFile("imported.png"))
        assertThat(choices.discarded).isEmpty()
    }

    @Test fun trailingSpaceDoesNotPinThePublishersName() {
        show(app.copy(label = "Chrome "))
        pickFromGallery()
        compose.onNodeWithText(text(R.string.rename_save)).performClick()
        assertThat(saved).containsExactly(null to CustomIcon.FromFile("imported.png"))
    }

    private fun checkEditor() {
        show()
        val title = compose.onNodeWithText(text(R.string.edit_title)).fetchSemanticsNode()
        // 24 dp outside and 24 dp inside the dialog.
        assertThat(title.boundsInRoot.left).isWithin(1f).of(48f * res.displayMetrics.density)
        compose.onNodeWithText("Chrome").performTextReplacement("Browser")
        compose.onNodeWithText(text(R.string.rename_save)).performClick()
        assertThat(saved).containsExactly("Browser" to null)
    }

    @Test fun editorMargins() = checkEditor()
    @Test @Config(qualifiers = "en-w360dp-h720dp") fun editorAt360() = checkEditor()
    @Test @Config(qualifiers = "en-w400dp-h720dp") fun editorAt400() = checkEditor()
    @Test @Config(qualifiers = "en-w411dp-h720dp") fun editorAt411() = checkEditor()

    @Test fun savingKeepsTheNameAndAPackIconPicked() {
        show()

        openPicker()
        compose.onNodeWithText("Example Icons").performClick()
        compose.waitForIdle()
        // The pack's own match for Chrome comes first, marked.
        compose.onNodeWithText(text(R.string.icon_suggested)).assertIsDisplayed()
        compose.onAllNodesWithContentDescription("google maps")[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.rename_save)).performClick()

        // The name was left as it was: none is saved, so a later rename by the app still shows.
        assertThat(saved).containsExactly(null to CustomIcon.FromPack("com.example.pack", "google_maps"))
        assertThat(dismissed).isEqualTo(1)
    }

    /** A dispatcher that runs what it is given only when the test says so, on the test's own thread. */
    private class PacedDispatcher : CoroutineDispatcher() {
        private val waiting = ArrayDeque<Runnable>()

        override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
            synchronized(waiting) { waiting.addLast(block) }
        }

        fun runAll() {
            while (true) (synchronized(waiting) { waiting.removeFirstOrNull() } ?: return).run()
        }
    }

    /**
     * Review round 12, from a full test run of our own. The picker read its packs and their icons on the IO
     * dispatcher, whatever the test did: what was read came back at a time of its own, and a test that looked
     * as soon as the screen was idle found the pack's icons not there yet on a busy machine. The picker reads
     * on the dispatcher its place gives it ([LocalBackgroundDispatcher]): here one that runs only when told,
     * so nothing is there before, and everything is there after.
     */
    @Test fun thePickerReadsOnTheDispatcherItsPlaceGivesIt() {
        val paced = PacedDispatcher()
        show(background = paced)
        openPicker()

        compose.onNodeWithText("Example Icons").assertDoesNotExist()
        paced.runAll()
        compose.waitForIdle()
        compose.onNodeWithText("Example Icons").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.icon_suggested)).assertDoesNotExist()
        paced.runAll()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.icon_suggested)).assertIsDisplayed()
    }

    @Test fun anOpenPickerReadsItsListAndSuggestionAgainAfterRecovery() {
        val epochs = androidx.compose.runtime.mutableStateOf(org.arkikeskus.launcher.model.IconEpochs())
        var recovered = false
        val pack = object : IconChoices by choices {
            override fun icons(pack: String) = if (recovered) listOf("google_chrome") else emptyList()
            override fun suggestion(pack: String, app: AppItem) = "google_chrome".takeIf { recovered }
        }
        compose.setContent {
            CompositionLocalProvider(
                LocalIconChoices provides pack,
                org.arkikeskus.launcher.ui.component.LocalIconEpochs provides epochs.value,
                LocalBackgroundDispatcher provides Dispatchers.Unconfined,
            ) { EditAppDialog(app = app, onSave = { _, _ -> }, onReset = {}, onDismiss = {}) }
        }
        openPicker()
        compose.onNodeWithText("Example Icons").performClick()
        compose.onNodeWithText(text(R.string.icon_suggested)).assertDoesNotExist()
        compose.runOnIdle {
            recovered = true
            epochs.value = epochs.value.bumpGlobal()
        }
        compose.onNodeWithText(text(R.string.icon_suggested)).assertIsDisplayed()
    }

    @Test fun theSearchNarrowsThePacksIcons() {
        show()

        openPicker()
        compose.onNodeWithText("Example Icons").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.icon_search)).performTextInput("calc")
        compose.waitForIdle()

        compose.onAllNodesWithContentDescription("calculator")[0].assertExists()
        compose.onAllNodesWithContentDescription("google maps").fetchSemanticsNodes().let { assertThat(it).isEmpty() }
    }

    /** The grid keys its tiles: a drawable named like the suggestion's own key must not clash with it. */
    @Test fun aPackIconNamedLikeTheSuggestionsKeyStillShows() {
        val packWithClash = object : IconChoices by choices {
            override fun icons(pack: String) = listOf("google_chrome", "suggested")
        }
        compose.setContent {
            CompositionLocalProvider(LocalIconChoices provides packWithClash, LocalBackgroundDispatcher provides Dispatchers.Unconfined) {
                EditAppDialog(app = app, onSave = { _, _ -> }, onReset = {}, onDismiss = {})
            }
        }
        compose.waitForIdle()

        openPicker()
        compose.onNodeWithText("Example Icons").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.icon_suggested)).assertIsDisplayed()
        compose.onAllNodesWithContentDescription("suggested")[0].assertExists()
    }

    @Test fun aTypedNameIsSaved() {
        show()

        compose.onNodeWithText("Chrome").performTextReplacement("Browser")
        compose.onNodeWithText(text(R.string.rename_save)).performClick()

        assertThat(saved).containsExactly("Browser" to null)
    }

    @Test fun theOriginalIconClearsAPickedOne() {
        show(app.copy(customIcon = CustomIcon.FromPack("com.example.pack", "calculator")))

        openPicker()
        compose.onNodeWithText(text(R.string.icon_original)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.rename_save)).performClick()

        assertThat(saved).containsExactly(null to null)
    }

    @Test fun resetBringsBackTheOriginalNameAndIcon() {
        show(app.copy(customIcon = CustomIcon.FromPack("com.example.pack", "calculator")))

        compose.onNodeWithText(text(R.string.rename_reset)).performClick()

        assertThat(resets).isEqualTo(1)
        assertThat(saved).isEmpty()
    }

    private val maps = AppItem("com.maps", "Main", Process.myUserHandle(), 0L, "Maps")
    private val picked = mutableListOf<AppItem?>()

    /** Home's dialog offers the swipe-up row: [target] is the app a swipe up on this icon opens today. */
    private fun showWithSwipeUp(target: AppItem? = null) {
        compose.setContent {
            CompositionLocalProvider(LocalIconChoices provides choices, LocalBackgroundDispatcher provides Dispatchers.Unconfined) {
                EditAppDialog(
                    app = app,
                    onSave = { name, icon -> saved += name to icon },
                    onReset = { resets++ },
                    onDismiss = { dismissed++ },
                    swipeUp = SwipeUpChoice(target = target, apps = listOf(app, maps), onPick = { picked += it }),
                )
            }
        }
        compose.waitForIdle()
    }

    /** "Swipe up opens": none by default; the picker lists every OTHER app, and a pick is saved at once. */
    @Test fun theSwipeUpRowOffersEveryOtherAppAndSavesThePickAtOnce() {
        showWithSwipeUp()
        compose.onNodeWithText(text(R.string.edit_swipe_up)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.edit_swipe_up_none)).assertIsDisplayed()

        compose.onNodeWithText(text(R.string.edit_swipe_up)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.edit_swipe_up_none_option)).assertIsDisplayed()
        // Never itself: the one "Chrome" on screen is the name field, not a picker entry.
        assertThat(compose.onAllNodesWithText("Chrome").fetchSemanticsNodes()).hasSize(1)
        compose.onNodeWithText("Maps").performClick()
        compose.waitForIdle()

        assertThat(picked).containsExactly(maps)
        assertThat(saved).isEmpty()
        compose.onAllNodesWithText(text(R.string.edit_swipe_up_none_option)).fetchSemanticsNodes().let { assertThat(it).isEmpty() }
    }

    @Test fun theSwipeUpRowShowsTheTargetAndNoneClearsIt() {
        showWithSwipeUp(target = maps)
        compose.onNodeWithText("Maps").assertIsDisplayed()

        compose.onNodeWithText(text(R.string.edit_swipe_up)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.edit_swipe_up_none_option)).performClick()
        compose.waitForIdle()

        assertThat(picked).containsExactly(null)
        compose.onNodeWithText(text(R.string.edit_swipe_up_none)).assertIsDisplayed()
    }

    /** "Swipe down opens" is a row of its own under the swipe-up one, with its own target and pick. */
    @Test fun theSwipeDownRowHasItsOwnTargetAndPick() {
        val pickedDown = mutableListOf<AppItem?>()
        compose.setContent {
            CompositionLocalProvider(LocalIconChoices provides choices, LocalBackgroundDispatcher provides Dispatchers.Unconfined) {
                EditAppDialog(
                    app = app,
                    onSave = { name, icon -> saved += name to icon },
                    onReset = { resets++ },
                    onDismiss = { dismissed++ },
                    swipeUp = SwipeUpChoice(target = null, apps = listOf(app, maps), onPick = { picked += it }),
                    swipeDown = SwipeUpChoice(target = null, apps = listOf(app, maps), onPick = { pickedDown += it }),
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.edit_swipe_up)).assertIsDisplayed()
        // The lower row is reached by scrolling the dialog on a small screen.
        compose.onNodeWithText(text(R.string.edit_swipe_down)).performScrollTo().assertIsDisplayed()

        compose.onNodeWithText(text(R.string.edit_swipe_down)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Maps").performClick()
        compose.waitForIdle()

        assertThat(pickedDown).containsExactly(maps)
        assertThat(picked).isEmpty()
        assertThat(saved).isEmpty()
    }

    /** The drawer's dialog (and a dock app's): no swipe-up row without the choice. */
    @Test fun withoutTheChoiceThereIsNoSwipeUpRow() {
        show()

        compose.onAllNodesWithText(text(R.string.edit_swipe_up)).fetchSemanticsNodes().let { assertThat(it).isEmpty() }
        compose.onAllNodesWithText(text(R.string.edit_swipe_down)).fetchSemanticsNodes().let { assertThat(it).isEmpty() }
    }

    @Test fun withoutIconPacksThePickerSaysSo() {
        val none = object : IconChoices by choices {
            override fun packs() = emptyList<IconPackChoice>()
        }
        compose.setContent {
            CompositionLocalProvider(LocalIconChoices provides none, LocalBackgroundDispatcher provides Dispatchers.Unconfined) {
                EditAppDialog(app = app, onSave = { _, _ -> }, onReset = {}, onDismiss = {})
            }
        }
        compose.waitForIdle()

        openPicker()

        compose.onNodeWithText(text(R.string.icon_packs_none)).assertIsDisplayed()
        compose.onNodeWithText(text(R.string.icon_from_gallery)).assertIsDisplayed()
    }
}
