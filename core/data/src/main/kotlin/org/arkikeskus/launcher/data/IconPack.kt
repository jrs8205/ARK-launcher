package org.arkikeskus.launcher.data

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.Xml
import androidx.core.content.res.ResourcesCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.FileNotFoundException
import java.util.concurrent.CompletableFuture
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.arkikeskus.launcher.model.IconEpochs
import org.xmlpull.v1.XmlPullParser

/** An installed icon pack, for the settings picker. */
data class IconPackInfo(val packageName: String, val label: String)

/**
 * A parsed third-party icon pack (the de-facto ADW/Nova `appfilter.xml` format). Maps an app component
 * to one of the pack's drawables. Unmapped apps keep their normal icon (modern launchers such as
 * Lawnchair no longer mask unmapped icons into the pack style, and most current packs ship no mask).
 */
class IconPack(
    private val packageName: String,
    private val res: Resources,
    private val componentMap: Map<String, String>,
) {
    /** The pack's drawable for [component], or null if the pack doesn't map it. */
    fun getIcon(component: ComponentName): Drawable? {
        val name = drawableName(component) ?: return null
        return packDrawable(res, packageName, name)
    }

    /** The name of the drawable the pack maps [component] to — its own match for the app. */
    fun drawableName(component: ComponentName): String? = componentMap["${component.packageName}/${component.className}"]

    /** Every drawable the appfilter maps an app to, once each — the pack's icons when it lists none. */
    fun mappedDrawables(): List<String> = componentMap.values.distinct()
}

/** A missing resource name is final. A known resource that fails to load may recover on retry. */
@SuppressLint("DiscouragedApi")
private fun packDrawable(res: Resources, pkg: String, name: String): Drawable? {
    val id = res.getIdentifier(name, "drawable", pkg)
    if (id == 0) return null
    return ResourcesCompat.getDrawable(res, id, null)
        ?: throw Resources.NotFoundException("Could not load drawable $pkg/$name")
}

/**
 * The drawables an icon pack lists for icon pickers in its `drawable.xml` (`<item drawable="…"/>`,
 * grouped under `<category>`s), once each and in the pack's order.
 */
internal fun parseDrawableList(parser: XmlPullParser): List<String> {
    val names = LinkedHashSet<String>()
    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
        if (event == XmlPullParser.START_TAG && parser.name == "item") {
            parser.getAttributeValue(null, "drawable")?.takeIf { it.isNotBlank() }?.let(names::add)
        }
        event = parser.next()
    }
    return names.toList()
}

/**
 * Discovers installed icon packs and loads/parses them on demand (cached). Injected into
 * [LauncherAppsSource] so icon resolution can consult the user's selected pack, and into the settings
 * feature for the picker list.
 */
@Singleton
class IconPackRepository internal constructor(
    private val context: Context,
    private val retryScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val now: () -> Long = SystemClock::elapsedRealtime,
    /** Reads and parses one pack's appfilter: slow for a big pack, so it runs outside the monitor. */
    private val loader: (String) -> IconPack?,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(context, loader = AppFilterLoader(context)::load)

    internal val iconEpochs = MutableStateFlow(IconEpochs())

    // Each package event replaces the state, including any delayed retry. The in-flight read
    // stays registered until it leaves the parser, so even across an update only one parser runs.
    private class State {
        var complete = false
        var pack: IconPack? = null
        var failed = false
        var retries = 0
        var nextSeriesAt = 0L
        var timer: Job? = null
        var names: List<String>? = null
    }

    private class Read(val state: State) {
        val result = CompletableFuture<IconPack?>()
    }

    private val states = HashMap<String, State>()
    private val loading = HashMap<String, Read>()
    // package -> its resources, for single drawables picked from it (see [drawable]).
    private val resources = HashMap<String, Resources?>()

    /** Apps that declare one of the de-facto icon-pack theme intents, for the settings picker. Packs
     *  declare these either as an ACTION (Nova/ADW/Go) or as a category on a MAIN activity (Apex/Tesla),
     *  so we query both styles. */
    fun installedPacks(): List<IconPackInfo> {
        val pm = context.packageManager
        val packages = LinkedHashSet<String>()
        val intents = THEME_ACTIONS.map { Intent(it) } +
            THEME_CATEGORIES.map { Intent(Intent.ACTION_MAIN).addCategory(it) }
        for (intent in intents) {
            val list = runCatching { pm.queryIntentActivities(intent, 0) }.getOrElse { emptyList() }
            list.forEach { packages.add(it.activityInfo.packageName) }
        }
        return packages.mapNotNull { pkg ->
            runCatching {
                IconPackInfo(pkg, pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString())
            }.getOrNull()
        }.sortedBy { it.label.lowercase() }
    }

    /** Drops [pkg]'s cached parse, resources and icon list (the pack was updated/uninstalled) so the
     *  next use re-reads them. Returns true if any of them was cached — incl. a cached negative, and a
     *  pack read only for a picked icon — so the caller knows any already rasterized icons may be stale. */
    @Synchronized
    fun invalidate(pkg: String): Boolean {
        val state = states.remove(pkg)
        state?.timer?.cancel()
        val hadResources = resources.containsKey(pkg)
        resources.remove(pkg)
        return state != null || hadResources || loading.containsKey(pkg)
    }

    internal fun invalidateAll(packages: Array<out String>): Boolean {
        var changed = false
        for (pkg in packages) if (invalidate(pkg)) changed = true
        return changed
    }

    /** Every icon the pack [pkg] offers for picking: its `drawable.xml` list (res/xml or assets),
     *  else the icons its appfilter maps; only names the pack really has. Cached. */
    // An icon pack's icons exist only as named resources of another app: looking them up by name is
    // the only way to reach them (as in every launcher that reads icon packs).
    @SuppressLint("DiscouragedApi")
    fun iconNames(pkg: String): List<String> {
        while (true) {
            val state = synchronized(this) {
                states.getOrPut(pkg, ::State).also { it.names?.let { names -> return names } }
            }
            val res = runCatching { packResources(pkg) }.getOrNull() ?: return emptyList()
            var listRead = true
            val listed = try {
                readDrawableList(pkg, res)
            } catch (_: FileNotFoundException) {
                emptyList()
            } catch (error: Exception) {
                android.util.Log.w("IconPack", "Could not read drawable list for " + pkg, error)
                listRead = false
                emptyList()
            } catch (error: OutOfMemoryError) {
                android.util.Log.w("IconPack", "Could not read drawable list for " + pkg, error)
                listRead = false
                emptyList()
            }
            val mapped = if (listed.isEmpty()) get(pkg) else null
            val candidates = listed.ifEmpty { mapped?.mappedDrawables().orEmpty() }
            val names = candidates.filter { res.getIdentifier(it, "drawable", pkg) != 0 }
            synchronized(this) {
                if (states[pkg] === state) {
                    val absent = state.complete && state.pack == null
                    if (listRead && (listed.isNotEmpty() || mapped != null || absent)) state.names = names
                    return names
                }
            }
        }
    }

    /** The pack [pkg]'s own match for [component] (its appfilter), to show first in the picker. */
    fun suggestion(pkg: String, component: ComponentName): String? = get(pkg)?.drawableName(component)

    @SuppressLint("DiscouragedApi")
    private fun readDrawableList(pkg: String, res: Resources): List<String> {
        val xmlId = res.getIdentifier("drawable", "xml", pkg)
        if (xmlId != 0) return res.getXml(xmlId).use(::parseDrawableList)
        return context.createPackageContext(pkg, 0).assets.open("drawable.xml").use { stream ->
            parseDrawableList(Xml.newPullParser().apply { setInput(stream, null) })
        }
    }

    /** The drawable [name] of the installed pack [pkg] — an icon picked from it for one app or
     *  folder — or null when the pack or the drawable is gone. */
    fun drawable(pkg: String, name: String): Drawable? =
        packResources(pkg)?.let { packDrawable(it, pkg, name) }

    @Synchronized
    private fun packResources(pkg: String): Resources? = resources.getOrPut(pkg) {
        try {
            context.packageManager.getResourcesForApplication(pkg)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    fun get(pkg: String): IconPack? = read(pkg, expected = null)

    private fun read(pkg: String, expected: State?): IconPack? {
        if (pkg.isBlank()) return null
        while (true) {
            var leader = false
            val attempt = synchronized(this) {
                if (expected != null && states[pkg] !== expected) return null
                val state = states.getOrPut(pkg, ::State)
                loading[pkg] ?: run {
                    if (state.complete) return state.pack
                    if (state.timer != null || now() < state.nextSeriesAt) return null
                    leader = true
                    Read(state).also { loading[pkg] = it }
                }
            }
            if (leader) loadOnce(pkg, attempt)
            val pack = attempt.result.join()
            synchronized(this) {
                if (states[pkg] === attempt.state) return pack
            }
        }
    }

    private fun loadOnce(pkg: String, attempt: Read) {
        var pack: IconPack? = null
        var failure: Throwable? = null
        try {
            pack = loader(pkg)
        } catch (error: Throwable) {
            failure = error
            if (error !is Exception && error !is OutOfMemoryError) throw error
            android.util.Log.w("IconPack", "Could not read pack " + pkg, error)
        } finally {
            synchronized(this) {
                loading.remove(pkg)
                val state = attempt.state
                if (states[pkg] === state) {
                    if (failure == null) {
                        state.pack = pack
                        state.complete = true
                        if (state.failed && pack != null) iconEpochs.update { it.bumpGlobal() }
                    } else if (failure is Exception || failure is OutOfMemoryError) {
                        state.failed = true
                        scheduleRetry(pkg, state)
                    }
                }
                attempt.result.complete(pack)
            }
        }
    }

    /** Called under the monitor. A tile arriving during a delay gets its ordinary fallback. */
    private fun scheduleRetry(pkg: String, state: State) {
        if (state.retries == RETRY_DELAYS.size) {
            state.nextSeriesAt = now() + COOLDOWN
            state.retries = 0
            return
        }
        val wait = RETRY_DELAYS[state.retries++]
        state.timer = retryScope.launch {
            delay(wait)
            synchronized(this@IconPackRepository) {
                if (states[pkg] !== state) return@launch
                state.timer = null
            }
            read(pkg, expected = state)
        }
    }

    private companion object {
        val RETRY_DELAYS = longArrayOf(1000L, 3000L, 10_000L)
        const val COOLDOWN = 60_000L

        /** Theme identifiers packs declare as an intent ACTION (Nova/ADW/Go/Atom/Lawnchair). */
        val THEME_ACTIONS = listOf(
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.gau.go.launcherex.theme",
            "com.dlto.atom.launcher.THEME",
            "ch.deletescape.lawnchair.ICONPACK",
            "app.lawnchair.icons.THEMED_ICON",
        )

        /** Theme identifiers packs declare as a CATEGORY on a MAIN activity (Apex/Tesla/Fede). */
        val THEME_CATEGORIES = listOf(
            "com.anddoes.launcher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.fede.launcher.THEME_ICONPACK",
        )
    }
}

/** Reads a pack's `appfilter` (res/xml, else assets) into an [IconPack]; null when it has none. */
internal class AppFilterLoader(
    private val context: Context,
    private val openAsset: (String) -> java.io.InputStream = { pkg ->
        context.createPackageContext(pkg, 0).assets.open("appfilter.xml")
    },
) {
    fun load(pkg: String): IconPack? {
        val pm = context.packageManager
        val app = try {
            pm.getApplicationInfo(pkg, PackageManager.GET_SHARED_LIBRARY_FILES)
        } catch (_: PackageManager.NameNotFoundException) {
            return null
        }
        // Once the package is known to exist, an unavailable resource table is a read failure.
        val res = pm.getResourcesForApplication(app)
        val xmlId = res.getIdentifier("appfilter", "xml", pkg)
        if (xmlId != 0) return res.getXml(xmlId).use { parse(pkg, res, it) }
        val stream = try {
            openAsset(pkg)
        } catch (_: FileNotFoundException) {
            return null
        }
        return stream.use {
            val parser = Xml.newPullParser().apply { setInput(it, null) }
            parse(pkg, res, parser)
        }
    }

    private fun parse(pkg: String, res: Resources, parser: XmlPullParser): IconPack {
        val map = HashMap<String, String>()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "item") {
                val comp = componentKey(parser.getAttributeValue(null, "component"))
                val drawable = parser.getAttributeValue(null, "drawable")
                if (comp != null && !drawable.isNullOrEmpty() && comp !in map) map[comp] = drawable
            }
            event = parser.next()
        }
        return IconPack(packageName = pkg, res = res, componentMap = map)
    }

    /** "ComponentInfo{pkg/cls}" → "pkg/cls" (the map key); null for non-component entries. */
    private fun componentKey(raw: String?): String? {
        if (raw == null) return null
        val inner = raw.substringAfter('{', "").substringBefore('}', "")
        return inner.takeIf { it.isNotEmpty() && '/' in inner }
    }
}
