package org.arkikeskus.launcher.data

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherActivityInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import coil3.ImageLoader
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.arkikeskus.launcher.model.AppItem
import org.arkikeskus.launcher.model.CustomIcon
import org.arkikeskus.launcher.model.IconRequest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplicationPackageManager
import org.robolectric.shadows.ShadowLog
import java.io.FileNotFoundException
import javax.inject.Provider

private const val PACK = "test.icons"

@Implements(className = "android.app.ApplicationPackageManager")
class PackPackageManager : ShadowApplicationPackageManager() {
    @Implementation
    override fun getApplicationInfo(name: String, flags: Int): ApplicationInfo {
        if (name != PACK) return super.getApplicationInfo(name, flags)
        requestedFlags = flags
        return ApplicationInfo().apply { packageName = name }
    }

    @Implementation
    override fun getResourcesForApplication(app: ApplicationInfo): Resources =
        if (app.packageName == PACK) packResources else super.getResourcesForApplication(app)

    @Implementation
    override fun getResourcesForApplication(name: String): Resources =
        if (name == PACK) packResources else super.getResourcesForApplication(name)

    companion object {
        lateinit var packResources: Resources
        var requestedFlags = 0
    }
}

@Implements(LauncherActivityInfo::class)
class TileActivityInfo {
    @Implementation
    protected fun getBadgedIcon(density: Int): Drawable {
        ownReads++
        ownFailure?.let { throw it }
        return object : ColorDrawable() {
            override fun draw(canvas: Canvas) { drawn += "app" }
        }
    }

    @Implementation
    protected fun getIcon(density: Int): Drawable =
        object : android.graphics.drawable.AdaptiveIconDrawable(ColorDrawable(), ColorDrawable()) {
            override fun getMonochrome(): Drawable = object : ColorDrawable(android.graphics.Color.WHITE) {
                override fun draw(canvas: Canvas) { drawn += "themed" }
            }
        }

    companion object {
        var ownReads = 0
        var ownFailure: RuntimeException? = null
        val drawn = mutableListOf<String>()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [PackPackageManager::class, TileActivityInfo::class])
class AppIconPackFallbackTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val app = AppItem("test.app", "test.app.Main", Process.myUserHandle(), 0, "Test app")
    private var packReads = 0
    private var failures = 0
    private var name: String? = "present"
    private val packErrors = mutableListOf<Throwable>()

    @Before fun setUp() {
        TileActivityInfo.drawn.clear()
        TileActivityInfo.ownReads = 0
        TileActivityInfo.ownFailure = null
        PackPackageManager.requestedFlags = 0
        val base = context.resources
        PackPackageManager.packResources = object : Resources(base.assets, base.displayMetrics, base.configuration) {
            override fun getIdentifier(name: String, defType: String?, defPackage: String?): Int =
                if (name == "present" && defType == "drawable") 42 else 0

            override fun getDrawable(id: Int, theme: Theme?): Drawable {
                if (++packReads <= failures) {
                    val error = OutOfMemoryError("pack attempt " + packReads)
                    packErrors += error
                    throw error
                }
                return object : ColorDrawable() {
                    override fun draw(canvas: Canvas) { TileActivityInfo.drawn += "pack" }
                }
            }
        }
        installFakeApp(context, app.packageName, app.label)
    }

    private suspend fun fetch(picked: Boolean = false, pack: String = PACK, themed: Boolean = false) {
        val packs = IconPackRepository(context) { pkg ->
            val mapping = name?.let { mapOf(app.componentName.flattenToString() to it) }.orEmpty()
            IconPack(pkg, PackPackageManager.packResources, mapping)
        }
        val source = LauncherAppsSource(context, packs, Provider<ImageLoader> { error("unused") },
            AppLabelCache(InMemoryAppLabelStore()), FakeProfileSystem(emptyList()))
        val request = if (picked) IconRequest(app.copy(customIcon = CustomIcon.FromPack(PACK, name!!)))
            else IconRequest(app, iconPack = pack, themed = themed)
        assertThat(AppIconFetcher(request, source, CustomIconSource(context, packs)).fetch()).isNotNull()
    }

    private suspend fun recovers(picked: Boolean) {
        failures = 1
        fetch(picked)
        assertThat(TileActivityInfo.drawn).containsExactly("pack")
        assertThat(packReads).isEqualTo(2)
        assertThat(TileActivityInfo.ownReads).isEqualTo(0)
        assertThat(tileLog()).isEmpty()
    }

    private suspend fun exhausts(picked: Boolean) {
        failures = 4
        fetch(picked)
        assertThat(packReads).isEqualTo(4)
        assertThat(TileActivityInfo.ownReads).isEqualTo(1)
        assertThat(TileActivityInfo.drawn).containsExactly("app")
        assertThat(tileLog().single().throwable).isSameInstanceAs(packErrors.last())
    }

    private fun tileLog() = ShadowLog.getLogsForTag("IconPack").filter { it.msg.contains(app.key) }

    @Test fun mappedDrawableRecovers() = runTest { recovers(false) }
    @Test fun pickedDrawableRecovers() = runTest { recovers(true) }
    @Test fun exhaustedMappedDrawableUsesOwnIconOnce() = runTest { exhausts(false) }
    @Test fun exhaustedPickedDrawableUsesOwnIconOnce() = runTest { exhausts(true) }

    @Test fun onlyAnEmptyPackChoiceThemesAnUnmappedApp() = runTest {
        name = null
        fetch(themed = true)
        fetch(pack = "", themed = true)
        assertThat(TileActivityInfo.drawn).containsExactly("app", "themed").inOrder()
    }

    @Test fun absentMappingOrUnshippedDrawableUsesOwnIconImmediately() = runTest {
        name = null
        fetch()
        name = "not_shipped"
        fetch()
        fetch(picked = true)
        assertThat(packReads).isEqualTo(0)
        assertThat(TileActivityInfo.ownReads).isEqualTo(3)
        assertThat(TileActivityInfo.drawn).containsExactly("app", "app", "app")
        assertThat(tileLog()).isEmpty()
    }

    @Test fun terminalOwnIconFailureLogsOneLineWithTheAppKeyAndCause() = runTest {
        name = null
        TileActivityInfo.ownFailure = IllegalStateException("profile not ready")
        fetch()
        assertThat(TileActivityInfo.ownReads).isEqualTo(4)
        assertThat(tileLog()).hasSize(1)
        assertThat(tileLog().single().throwable).isSameInstanceAs(TileActivityInfo.ownFailure)
    }

    @Test fun theAppfilterReaderAsksForSharedLibraries() {
        AppFilterLoader(context) { throw FileNotFoundException("appfilter.xml") }.load(PACK)
        assertThat(PackPackageManager.requestedFlags and PackageManager.GET_SHARED_LIBRARY_FILES)
            .isEqualTo(PackageManager.GET_SHARED_LIBRARY_FILES)
    }
}
