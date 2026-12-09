package org.arkikeskus.launcher.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.Log
import coil3.ImageLoader
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.arkikeskus.launcher.model.IconRequest

/**
 * Coil fetcher that resolves an [IconRequest]'s launcher icon via [LauncherAppsSource]. The icon is
 * **rasterized to a Bitmap once** here rather than handed to Coil as a live Drawable: launcher icons
 * are usually AdaptiveIconDrawables that re-composite their layers on every draw, which makes a
 * scrolling grid stutter. A cached Bitmap is just a cheap blit per frame. The [IconRequest] carries
 * the themed/dark flags so the source can pick the Material You monochrome icon when requested.
 */
class AppIconFetcher(
    private val data: IconRequest,
    private val source: LauncherAppsSource,
    private val custom: CustomIconSource,
) : Fetcher {
    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        resolveIconWithRetries(
            appKey = data.app.key,
            preferred = {
                data.app.customIcon?.let { custom.loadDrawable(it, data.shape) }
                    ?: source.loadPackIcon(data.app, data.iconPack)
            },
            own = {
                source.loadOwnIcon(data.app, data.themed && data.iconPack.isBlank(), data.dark, data.themeAll, data.shape)
            },
            fallback = source::defaultAppIcon,
        )
    }

    class Factory(private val source: LauncherAppsSource, private val custom: CustomIconSource) : Fetcher.Factory<IconRequest> {
        override fun create(data: IconRequest, options: Options, imageLoader: ImageLoader): Fetcher =
            AppIconFetcher(data, source, custom)
    }
}

private val ICON_RETRY_DELAYS = longArrayOf(150, 400, 1000)

internal suspend fun resolveIconWithRetries(
    appKey: String,
    preferred: () -> Drawable?,
    own: () -> Drawable?,
    fallback: () -> Drawable,
): FetchResult {
    var lastFailure: Throwable? = null
    fun render(load: () -> Drawable?): FetchResult? {
        try {
            return load()?.let(::iconResult)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            lastFailure = error
        } catch (error: OutOfMemoryError) {
            lastFailure = error
        }
        return null
    }

    var tryingPreferred = false
    for (attempt in 0..ICON_RETRY_DELAYS.size) {
        tryingPreferred = true
        render {
            preferred() ?: run {
                tryingPreferred = false
                own()
            }
        }?.let { return it }
        if (attempt < ICON_RETRY_DELAYS.size) delay(ICON_RETRY_DELAYS[attempt])
    }

    val ownResult = if (tryingPreferred) render(own) else null
    Log.w("IconPack", "Using fallback for $appKey after icon retries", lastFailure)
    return ownResult ?: iconResult(fallback())
}

/** [drawable] drawn once into a bitmap (see [AppIconFetcher]) as Coil's result. */
internal fun iconResult(drawable: Drawable): FetchResult {
    val bitmap = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, ICON_PX, ICON_PX)
    drawable.draw(canvas)
    return ImageFetchResult(
        image = bitmap.asImage(),
        isSampled = false,
        dataSource = DataSource.DISK,
    )
}
