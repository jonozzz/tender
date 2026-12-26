package nl.wiebenieuwenhuis.tender.ui.components

import kotlinx.coroutines.flow.first
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.wiebenieuwenhuis.tender.TenderApplication
import nl.wiebenieuwenhuis.tender.api.Http
import nl.wiebenieuwenhuis.tender.api.await
import okhttp3.Request

/** A picture from a Frigate server (with the login cookie), cached. */
@Composable
fun RemoteImage(
    url: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    contentDescription: String? = null,
) {
    val ctx = LocalContext.current
    // Two more tries when the picture did not load (Frigate busy or slow to answer): one slow
    // moment left object cards empty for good. Coil keeps no failures, so a new request loads it again.
    var attempt by remember(url) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    key(url, attempt) {
        AsyncImage(
            model = url?.let { ImageRequest.Builder(ctx).data(it).crossfade(true).build() },
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
            onError = { error ->
                // Not for an answer that will not change, such as a 404.
                val http = (error.result.throwable as? coil3.network.HttpException)?.response?.code
                if (attempt < 2 && (http == null || http >= 500)) scope.launch { delay(2000L * (attempt + 1)); attempt++ }
            },
        )
    }
}

/** The last frame shown per URL, so a picture shows at once when a screen comes back. */
object FrameCache {
    private val cache = LruCache<String, ImageBitmap>(48)
    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, b: ImageBitmap) { cache.put(key, b) }
}

/**
 * A picture that refreshes every `intervalMs` (a camera's latest frame). A failed load keeps the
 * previous frame, so a flaky connection never shows a broken image; nothing flickers in between.
 * `placeholderUrl`: a smaller frame to show from the cache until the first one arrives.
 * `paused`: stop refreshing while hidden behind live video, keeping the last frame underneath.
 */
@Composable
fun RefreshingImage(
    url: String,
    intervalMs: Long,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    placeholderUrl: String? = null,
    contentDescription: String? = null,
    paused: Boolean = false,
) {
    var bitmap by remember(url) { mutableStateOf(FrameCache.get(url) ?: placeholderUrl?.let { FrameCache.get(it) }) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(url, intervalMs, paused) {
        if (paused) return@LaunchedEffect
        while (isActive) {
            // Not while the app is out of sight; the next frame loads as soon as it is back.
            lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
            val sep = if (url.contains('?')) '&' else '?'
            val b = runCatching {
                Http.client.newCall(Request.Builder().url("$url${sep}_t=${System.currentTimeMillis() / 1000}").build()).await().use { res ->
                    if (!res.isSuccessful) null else withContext(Dispatchers.IO) {
                        val bytes = res.body.bytes()
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                    }
                }
            }.getOrNull()
            if (b != null) { bitmap = b; FrameCache.put(url, b) }
            if (intervalMs <= 0) break
            delay(if (b == null) maxOf(intervalMs, 2000) else intervalMs)
        }
    }
    Box(modifier.background(Color.Black)) {
        bitmap?.let { Image(it, contentDescription, Modifier.matchParentSize(), contentScale = contentScale) }
    }
}

/** 50 seconds (all ExoPlayer reads ahead) of a recording of 10 Mbit/s; less of a sharper one. */
const val RECORDING_BUFFER = 64 * 1024 * 1024
/** For previews and alert loops: small videos, several at once. */
const val SMALL_BUFFER = 8 * 1024 * 1024

/**
 * An ExoPlayer for Frigate's recordings and clips, with the login cookie. When a decoder fails to
 * start, the next one is tried: many tablets have a hardware HEVC decoder up to 1920×1088, which
 * refuses higher-resolution recordings (such as 2688×1520) where the software decoder plays them.
 * Android often reports every decoder as unable to play such a size, and ExoPlayer then tries only
 * the first one unless fallback is on.
 *
 * `buffer`: how much video it holds at most, in bytes. The buffer is on the app's own heap, which
 * is 256 MB on many phones, and ExoPlayer's default of over 130 MB per player let a sharp
 * recording beside a row of previews fill it: the app closed with an OutOfMemoryError.
 */
@OptIn(UnstableApi::class)
fun newExoPlayer(buffer: Int = RECORDING_BUFFER): ExoPlayer {
    val ctx = TenderApplication.context
    val factory = DefaultMediaSourceFactory(ctx).setDataSourceFactory(OkHttpDataSource.Factory(Http.client))
    val renderers = DefaultRenderersFactory(ctx).setEnableDecoderFallback(true)
    return ExoPlayer.Builder(ctx, renderers).setMediaSourceFactory(factory)
        .setLoadControl(DefaultLoadControl.Builder().setTargetBufferBytes(buffer).build()).build()
}

/** A player for recordings and clips, released when the composable leaves. Plays Frigate's HLS and MP4 with the login cookie. */
@OptIn(UnstableApi::class)
@Composable
fun rememberVideoPlayer(buffer: Int = RECORDING_BUFFER): ExoPlayer {
    val player = remember { newExoPlayer(buffer) }
    DisposableEffect(player) { onDispose { player.releaseWithOutput() } }
    return player
}

/** Loads a URL in the player; `.m3u8` as HLS. */
fun ExoPlayer.load(url: String, startMs: Long = 0, play: Boolean = true) {
    val item = MediaItem.Builder().setUri(url).apply {
        if (url.contains(".m3u8")) setMimeType(MimeTypes.APPLICATION_M3U8)
    }.build()
    setMediaItem(item, startMs)
    prepare()
    playWhenReady = play
}
