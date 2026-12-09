package org.arkikeskus.launcher.data

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class IconPackRecoveryTest {
    private val context: Application = RuntimeEnvironment.getApplication()

    @Test fun missingPackageAndMissingAssetArePermanentAbsences() {
        val reader = AppFilterLoader(context) { throw FileNotFoundException("appfilter.xml") }
        assertThat(reader.load("not.installed.here")).isNull()
        assertThat(reader.load(context.packageName)).isNull()
    }

    @Test fun brokenXmlAndReadFailureAreNotAbsences() {
        val malformed = AppFilterLoader(context) { "<resources><item></resources>".byteInputStream() }
        assertThrows(org.xmlpull.v1.XmlPullParserException::class.java) { malformed.load(context.packageName) }
        var closed = false
        val unreadable = AppFilterLoader(context) {
            object : InputStream() {
                override fun read(): Int = throw IOException("unreadable")
                override fun close() { closed = true }
            }
        }
        assertThrows(Exception::class.java) { unreadable.load(context.packageName) }
        assertThat(closed).isTrue()
    }

    @Test fun retriesAreSharedAndRecoverWithoutANewRequest() = runTest {
        var calls = 0
        val result = IconPack("pack", context.resources, emptyMap())
        val packs = IconPackRepository(context, backgroundScope, { testScheduler.currentTime }) {
            when (++calls) {
                1 -> throw OutOfMemoryError("simulated")
                2 -> throw IOException("temporary")
                else -> result
            }
        }
        assertThat(packs.get("pack")).isNull()
        repeat(30) { assertThat(packs.get("pack")).isNull() }
        advanceTimeBy(999); runCurrent()
        assertThat(calls).isEqualTo(1)
        advanceTimeBy(1); runCurrent()
        assertThat(calls).isEqualTo(2)
        advanceTimeBy(3000); runCurrent()
        assertThat(calls).isEqualTo(3)
        assertThat(packs.iconEpochs.value.global).isEqualTo(1)
        assertThat(packs.get("pack")).isSameInstanceAs(result)
        assertThat(calls).isEqualTo(3)
    }

    @Test fun retriesStopUntilCooldownAndAnEventCancelsTheOldSeries() = runTest {
        var calls = 0
        val packs = IconPackRepository(context, backgroundScope, { testScheduler.currentTime }) {
            calls++
            throw IOException("unavailable")
        }
        packs.get("pack")
        advanceTimeBy(14_001); runCurrent()
        assertThat(calls).isEqualTo(4)
        repeat(10) { packs.get("pack") }
        assertThat(calls).isEqualTo(4)
        advanceTimeBy(60_000); runCurrent()
        assertThat(calls).isEqualTo(4)
        packs.get("pack")
        assertThat(calls).isEqualTo(5)
        assertThat(packs.invalidate("pack")).isTrue()
        advanceTimeBy(2000); runCurrent()
        assertThat(calls).isEqualTo(5)
        packs.get("pack")
        assertThat(calls).isEqualTo(6)
    }

    @Test fun oneIconRetriesMissingAndUndrawableResultsBeforeItSucceeds() = runTest {
        var calls = 0
        val result = resolveIconWithRetries(
            appKey = "test/app/0",
            preferred = { null },
            own = {
                when (++calls) {
                    1 -> null
                    2 -> object : ColorDrawable() {
                        override fun draw(canvas: android.graphics.Canvas) = throw IllegalStateException("drawing failed")
                    }
                    else -> ColorDrawable(Color.BLUE)
                }
            },
            fallback = { error("unexpected fallback") },
        )
        assertThat(result).isNotNull()
        assertThat(calls).isEqualTo(3)
    }

    @Test fun exhaustedTileUsesTheSystemFallbackOnce() = runTest {
        var calls = 0
        var defaults = 0
        val result = resolveIconWithRetries(
            appKey = "test/app/0",
            preferred = { null },
            own = { calls++; null },
            fallback = { defaults++; context.packageManager.defaultActivityIcon },
        )
        assertThat(result).isNotNull()
        assertThat(calls).isEqualTo(4)
        assertThat(defaults).isEqualTo(1)
    }
}
