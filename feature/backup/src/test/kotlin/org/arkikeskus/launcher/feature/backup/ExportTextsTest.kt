package org.arkikeskus.launcher.feature.backup

import android.content.res.Configuration
import android.content.res.Resources
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.arkikeskus.launcher.data.LastBackup
import org.arkikeskus.launcher.data.backup.ExportProfileChangedException
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/**
 * A backup file holds ONE home profile, the one that is on. With several profiles the backup screen says which:
 * on the export button, in its result and beside the time of the last export, so nobody takes the file for a
 * backup of every profile. With one profile the texts are what they always were.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en")
class ExportTextsTest {
    private val context = RuntimeEnvironment.getApplication()
    private val res: Resources = context.resources

    private fun resourcesIn(language: String): Resources {
        val config = Configuration(res.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        return context.createConfigurationContext(config).resources
    }

    private val oneProfile = LastBackup(1, 1L, null)
    private val workIsOn = LastBackup(2, 1L, "Work")
    private val unnamedIsOn = LastBackup(1, 1L, "")

    @Test fun aProfileNeverExportedHasNoTimeToShow() {
        assertThat(lastBackupText(res, workIsOn.copy(timeMs = 0)) { "never" }).isNull()
    }

    /** With another profile on than the one the button named, nothing is exported, and the screen says so and
     *  what to do; any other failure is the plain one. */
    @Test fun anExportForAProfileThatIsNoLongerOnSaysThatNothingWasExported() {
        assertThat(exportFailureEvent(ExportProfileChangedException())).isEqualTo(BackupEvent.ExportProfileChanged)
        assertThat(exportFailureEvent(java.io.IOException("no space"))).isEqualTo(BackupEvent.Failed("no space"))
        val text = backupEventMessage(res, BackupEvent.ExportProfileChanged)
        assertThat(text).contains("nothing was exported")
        assertThat(BackupEvent.ExportProfileChanged.needsTimeToRead).isTrue()
        for (language in listOf("de", "es", "fi", "fr", "pl", "pt", "ru", "sc", "sv", "tr")) {
            assertWithMessage("$language is translated")
                .that(backupEventMessage(resourcesIn(language), BackupEvent.ExportProfileChanged)).isNotEqualTo(text)
        }
    }

    @Test fun withOneProfileTheTextsAreWhatTheyAlwaysWere() {
        assertThat(exportedProfileName(res, oneProfile)).isNull()
        assertThat(exportButtonText(res, oneProfile)).isEqualTo("Export to file")
        assertThat(lastBackupText(res, oneProfile) { "1/2/26, 3:04 PM" }).isEqualTo("Last: 1/2/26, 3:04 PM")
        assertThat(backupEventMessage(res, BackupEvent.Exported("b.json"))).isEqualTo("Backup saved")
    }

    /** Not read yet: the plain texts, never a name that is a guess. */
    @Test fun beforeTheProfilesAreReadNoProfileIsNamed() {
        assertThat(exportedProfileName(res, null)).isNull()
        assertThat(exportButtonText(res, null)).isEqualTo("Export to file")
        assertThat(lastBackupText(res, null) { "now" }).isNull()
    }

    @Test fun withSeveralProfilesTheButtonTheResultAndTheTimeNameTheOneThatIsExported() {
        assertThat(exportedProfileName(res, workIsOn)).isEqualTo("Work")
        assertThat(exportButtonText(res, workIsOn)).isEqualTo("Export profile “Work” to file")
        assertThat(lastBackupText(res, workIsOn) { "1/2/26, 3:04 PM" }).isEqualTo("Last backup of “Work”: 1/2/26, 3:04 PM")
        assertThat(backupEventMessage(res, BackupEvent.Exported("b.json", profile = "Work")))
            .isEqualTo("Backup of profile “Work” saved")
    }

    /** A profile the user never named goes under the name it is shown with everywhere, not an empty one. */
    @Test fun anUnnamedProfileIsNamedAsItIsShownEverywhere() {
        assertThat(exportedProfileName(res, unnamedIsOn)).isEqualTo("Home")
        assertThat(exportButtonText(res, unnamedIsOn)).isEqualTo("Export profile “Home” to file")
        assertThat(lastBackupText(res, unnamedIsOn) { "now" }).isEqualTo("Last backup of “Home”: now")
        assertThat(backupEventMessage(res, BackupEvent.Exported("b.json", profile = "")))
            .isEqualTo("Backup of profile “Home” saved")
        assertThat(exportButtonText(resourcesIn("fi"), unnamedIsOn)).isEqualTo("Vie profiili ”Koti” tiedostoon")
    }

    /** A translation that lost a placeholder would name no profile, or no time. */
    @Test fun everyLanguageNamesTheProfileAndTheTime() {
        for (language in listOf("de", "es", "fi", "fr", "pl", "pt", "ru", "sc", "sv", "tr")) {
            val translated = resourcesIn(language)
            assertWithMessage(language).that(exportButtonText(translated, workIsOn)).contains("Work")
            assertWithMessage(language).that(backupEventMessage(translated, BackupEvent.Exported("b.json", profile = "Work")))
                .contains("Work")
            val last = lastBackupText(translated, workIsOn) { "3:04" }
            assertWithMessage(language).that(last).contains("Work")
            assertWithMessage(language).that(last).contains("3:04")
            for (text in listOf(R.string.backup_export_profile, R.string.backup_exported_profile, R.string.backup_last_time_profile)) {
                assertWithMessage("$language is translated").that(translated.getString(text)).isNotEqualTo(res.getString(text))
            }
        }
    }

    @Test fun unreadableProfilesEndsWithAFullStopInEveryLanguage() {
        val languages = listOf("en", "de", "es", "fi", "fr", "pl", "pt", "ru", "sc", "sv", "tr")
        val missingFullStop = languages.filterNot { language ->
            resourcesIn(language).getString(R.string.backup_profiles_unreadable).endsWith(".")
        }
        assertWithMessage("Languages missing a full stop").that(missingFullStop).isEmpty()
    }
}
