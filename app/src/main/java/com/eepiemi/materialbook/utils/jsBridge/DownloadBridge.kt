package com.eepiemi.materialbook.utils.jsBridge

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.eepiemi.materialbook.R
import com.astryx.book.utils.httpsUrlOn
import com.astryx.book.utils.isFacebookCdnHost
import com.astryx.book.utils.isFacebookWebUrl
import com.astryx.book.utils.openFacebookPage
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.nio.ByteBuffer
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

// The page object scripts post downloads to (see scripts.js / download_content.js).
const val DOWNLOAD_LISTENER_NAME = "AstryxDownloads"

// Only Facebook/Messenger frames get the download (and clipboard) object at all.
internal val FACEBOOK_PAGE_ORIGINS = setOf(
    "https://facebook.com", "https://*.facebook.com",
    "https://messenger.com", "https://*.messenger.com"
)

/** A file saved (photos to Downloads, videos to Movies/Faceboost); [alreadySaved] when the same file was saved earlier this session. */
data class SavedDownload(val uri: Uri, val mimeType: String, val alreadySaved: Boolean)

/**
 * Saved downloads, for the page to show with an Open action. With nobody listening (the page
 * isn't on screen) the bridge shows a toast instead.
 */
object DownloadEvents {
    private val _saved = MutableSharedFlow<SavedDownload>(extraBufferCapacity = 4)
    val saved: SharedFlow<SavedDownload> = _saved.asSharedFlow()

    internal fun emit(download: SavedDownload): Boolean =
        _saved.subscriptionCount.value > 0 && _saved.tryEmit(download)
}

/** The name a download is saved under: `Facebook_20261012_093100.mp4`. */
fun downloadFileName(time: Date, extension: String): String =
    "Facebook_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(time)}.$extension"

/**
 * The MIME type to save a download as, or null when it isn't a photo or video. Parameters
 * (`;codecs=…`) and case are dropped. Anything else (an APK, an HTML page, an unknown type)
 * is refused, so a page can't drop arbitrary files into the user's storage.
 */
fun downloadMimeType(mimeType: String): String? {
    val type = mimeType.substringBefore(';').trim().lowercase()
    val (major, minor) = type.split('/', limit = 2).takeIf { it.size == 2 } ?: return null
    if (major != "image" && major != "video") return null
    if (minor.isEmpty() || !minor.all { it.isLetterOrDigit() || it in ".+-" }) return null
    return type
}

/**
 * Exposes downloads to the page. With WebView's message listener (WebView 83+, nearly every
 * device) only the main frame of a Facebook/Messenger page can reach it, not iframes or other
 * origins; on older WebViews it falls back to the `DownloadBridge` JS interface, which is still
 * limited to photos and videos.
 */
fun installDownloadBridge(webView: WebView, context: Context) {
    // The page's download button animates until the file is saved (or the save failed): download_content.js
    val bridge = DownloadBridge(context) {
        webView.post { webView.evaluateJavascript("window.__mbDownloadDone && window.__mbDownloadDone()", null) }
    }
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
        webView.addJavascriptInterface(bridge, "DownloadBridge")
        return
    }
    WebViewCompat.addWebMessageListener(webView, DOWNLOAD_LISTENER_NAME, FACEBOOK_PAGE_ORIGINS) { _, message, sourceOrigin, isMainFrame, _ ->
        if (!isMainFrame || !isFacebookWebUrl(sourceOrigin.toString())) return@addWebMessageListener
        val payload = message.data?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?: return@addWebMessageListener
        // The listener runs on the UI thread; fetching, decoding and writing a video doesn't belong there.
        val saver = DownloadBridge.saver
        when {
            payload.has("failed") -> bridge.downloadFailed()
            // Reels and videos: candidate addresses, muxed from separate video and audio when needed.
            payload.optString("call") == "downloadUrl" ->
                saver.execute { bridge.downloadUrl(payload.optString("a"), payload.optString("b")) }
            payload.optString("call") == "downloadBase64File" ->
                saver.execute { bridge.downloadBase64File(payload.optString("a"), payload.optString("b")) }
            payload.optString("call") == "toast" -> bridge.toast(payload.optString("a"))
            // A photo or video on Facebook's media servers: the app fetches it itself.
            payload.optString("url").isNotEmpty() -> {
                val url = payload.optString("url")
                val isVideo = payload.optBoolean("video")
                saver.execute { bridge.fetchAndSave(url, isVideo) }
            }
            else -> {
                val data = payload.optString("data")
                val mimeType = payload.optString("mimeType")
                saver.execute { bridge.downloadBase64File(data, mimeType) }
            }
        }
    }
}

class DownloadBridge(private val context: Context, private val onFinished: () -> Unit = {}) {
    @JavascriptInterface
    @Suppress("unused")
    fun toast(message: String) {
        ContextCompat.getMainExecutor(context).execute {
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * A video or photo by candidate addresses (download_content.js, `raw` is JSON of progressive /
     * unknown / video / audio lists). Reels arrive as separate DASH video and audio fragments:
     * those are merged with a muxer so the saved file has image and sound.
     */
    @JavascriptInterface
    @Suppress("unused")
    fun downloadUrl(raw: String, mimeType: String) {
        try {
            val type = downloadMimeType(mimeType)
            if (type == null) {
                toast(R.string.download_failed_invalid_data)
                return
            }
            val isVideo = type.startsWith("video/")
            val candidates = parseCandidateUrls(raw)
            var lastError: Exception? = null
            fun attempt(block: () -> Unit): Boolean = try {
                block(); true
            } catch (e: Exception) {
                lastError = e; false
            }

            if (isVideo) toast(R.string.download_started)
            // 1) Progressive (muxed) files already hold image and sound.
            val done = candidates.progressive.any { attempt { saveCandidate(it, type, requireAudio = true) } } ||
                // 2) Separate fragments: merge a video one and an audio one.
                (candidates.video.isNotEmpty() && candidates.audio.isNotEmpty() &&
                    attempt { downloadAndMux(candidates.video.first(), candidates.audio.first()) }) ||
                // 3) Unknown kinds, as they come.
                candidates.unknown.any { attempt { saveCandidate(it, type, requireAudio = false) } } ||
                // 4) A video-only fragment (no sound) is still better than nothing.
                candidates.video.any { attempt { saveCandidate(it, type, requireAudio = false) } }
            if (!done) throw lastError ?: IOException("No valid URL")
        } catch (e: Exception) {
            Log.w("Astryxbook", "Download failed (${e.javaClass.simpleName}: ${e.message})")
            toast(R.string.failed_to_save_file)
        } finally {
            onFinished()
        }
    }

    // The JS side sends { "progressive": [...], "unknown": [...], "video": [...], "audio": [...] };
    // a single URL or a plain JSON array (legacy payloads) are accepted too.
    private fun parseCandidateUrls(raw: String): CandidateUrls {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return CandidateUrls()
        if (trimmed.startsWith("{")) {
            return runCatching {
                val obj = JSONObject(trimmed)
                CandidateUrls(
                    progressive = toList(obj.optJSONArray("progressive")),
                    unknown = toList(obj.optJSONArray("unknown")),
                    video = toList(obj.optJSONArray("video")),
                    audio = toList(obj.optJSONArray("audio"))
                )
            }.getOrDefault(CandidateUrls())
        }
        if (trimmed.startsWith("[")) {
            return CandidateUrls(progressive = runCatching { toList(JSONArray(trimmed)) }.getOrDefault(emptyList()))
        }
        return CandidateUrls(progressive = listOf(trimmed))
    }

    private data class CandidateUrls(
        val progressive: List<String> = emptyList(),
        val unknown: List<String> = emptyList(),
        val video: List<String> = emptyList(),
        val audio: List<String> = emptyList()
    )

    private fun toList(array: JSONArray?): List<String> =
        if (array == null) emptyList()
        else (0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotBlank() } }

    // Downloads a candidate to a temp file, checks its tracks, then saves it.
    private fun saveCandidate(url: String, mimeType: String, requireAudio: Boolean) {
        val file = downloadToTemp(url)
        try {
            if (mimeType.startsWith("video/")) {
                if (!hasTrack(file, MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)) throw IOException("Response is audio only")
                if (requireAudio && !hasTrack(file, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)) {
                    throw IOException("Response has no audio track")
                }
            }
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType) ?: "mp4"
            file.inputStream().use { save(it, mimeType, extension) }
        } finally {
            file.delete()
        }
    }

    private fun downloadAndMux(videoUrl: String, audioUrl: String) {
        val videoFile = downloadToTemp(videoUrl)
        val audioFile = downloadToTemp(audioUrl)
        val outFile = File.createTempFile("mux", ".mp4", context.cacheDir)
        try {
            if (!hasTrack(videoFile, MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)) throw IOException("Video fragment has no video track")
            if (!hasTrack(audioFile, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)) throw IOException("Audio fragment has no audio track")
            mux(videoFile, audioFile, outFile)
            outFile.inputStream().use { save(it, "video/mp4", "mp4") }
        } finally {
            videoFile.delete()
            audioFile.delete()
            outFile.delete()
        }
    }

    // Downloads an address on Facebook's media servers (redirects included) to a temp file,
    // rejecting non-media responses (an expired signed URL is answered with an HTML page).
    private fun downloadToTemp(url: String): File {
        val address = httpsUrlOn(url, ::isFacebookCdnHost) ?: throw IOException("Invalid URL")
        val headers = mutableMapOf("User-Agent" to WebSettings.getDefaultUserAgent(context))
        CookieManager.getInstance().getCookie(address)?.takeIf { it.isNotEmpty() }?.let { headers["Cookie"] = it }
        val connection = openFacebookPage(address, headers, ::isFacebookCdnHost)
            ?: throw IOException("Redirected off Facebook's media servers")
        val file = File.createTempFile("dl", ".tmp", context.cacheDir)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
            val contentType = connection.contentType.orEmpty()
            if (contentType.startsWith("text/") || contentType.contains("html")) throw IOException("Response is not media content")
            connection.inputStream.use { input -> file.outputStream().use { input.copyTo(it, COPY_BUFFER) } }
            return file
        } catch (e: Exception) {
            file.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }

    // True when the file has a video / audio track. The audio-only DASH fragment must never be
    // saved as a video (it plays with sound but no image).
    private fun hasTrack(file: File, key: Int): Boolean {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(key) == "yes"
        } catch (e: Exception) {
            false
        } finally {
            runCatching { retriever.release() }
        }
    }

    // Merges a video fragment and an audio fragment into one MP4, samples interleaved in presentation-time order.
    private fun mux(videoFile: File, audioFile: File, outFile: File) {
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val videoTrack = findTrack(videoExtractor, wantVideo = true)
            val audioTrack = findTrack(audioExtractor, wantVideo = false)
            if (videoTrack < 0 || audioTrack < 0) throw IOException("No compatible tracks to merge")

            videoExtractor.selectTrack(videoTrack)
            audioExtractor.selectTrack(audioTrack)

            val videoIndex = muxer.addTrack(videoExtractor.getTrackFormat(videoTrack))
            val audioIndex = muxer.addTrack(audioExtractor.getTrackFormat(audioTrack))
            muxer.start()

            val videoBuffer = ByteBuffer.allocate(4 * 1024 * 1024)
            val audioBuffer = ByteBuffer.allocate(256 * 1024)
            val videoInfo = MediaCodec.BufferInfo()
            val audioInfo = MediaCodec.BufferInfo()

            var videoHas = readSample(videoExtractor, videoBuffer, videoInfo)
            var audioHas = readSample(audioExtractor, audioBuffer, audioInfo)

            while (videoHas || audioHas) {
                val videoFirst = videoHas && (!audioHas || videoInfo.presentationTimeUs <= audioInfo.presentationTimeUs)
                if (videoFirst) {
                    muxer.writeSampleData(videoIndex, videoBuffer, videoInfo)
                    videoHas = readSample(videoExtractor, videoBuffer, videoInfo)
                } else {
                    muxer.writeSampleData(audioIndex, audioBuffer, audioInfo)
                    audioHas = readSample(audioExtractor, audioBuffer, audioInfo)
                }
            }

            muxer.stop()
        } finally {
            runCatching { muxer.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private fun findTrack(extractor: MediaExtractor, wantVideo: Boolean): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/") == wantVideo) return i
        }
        return -1
    }

    private fun readSample(extractor: MediaExtractor, buffer: ByteBuffer, info: MediaCodec.BufferInfo): Boolean {
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) return false
        info.size = size
        info.presentationTimeUs = extractor.sampleTime
        info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        extractor.advance()
        return true
    }

    @JavascriptInterface
    @Suppress("unused")
    fun downloadBase64File(base64Data: String, mimeType: String) {
        try {
            saveBase64File(base64Data, mimeType)
        } finally {
            onFinished()
        }
    }

    private fun saveBase64File(base64Data: String, mimeType: String) {
        runCatching {
            val type = downloadMimeType(mimeType)
            if (type == null || !base64Data.contains(",")) {
                toast(R.string.download_failed_invalid_data)
                return
            }
            val data = Base64.decode(base64Data.split(",")[1], Base64.DEFAULT)

            val (finalData, finalMimeType, extension) = if (type.startsWith("image/")) {
                // Convert images to PNG for maximum compatibility; refuse what isn't one.
                val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
                if (bitmap == null) {
                    toast(R.string.download_failed_invalid_data)
                    return
                }
                val outputStream = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
                Triple(outputStream.toByteArray(), "image/png", "png")
            } else {
                // Keep videos as-is
                val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "mp4"
                Triple(data, type, ext)
            }

            save(ByteArrayInputStream(finalData), finalMimeType, extension)
        }.onFailure {
            toast(R.string.failed_to_save_file)
        }
    }

    /**
     * A photo or video the page shows, at its address on Facebook's media servers
     * (download_content.js): fetched here and written as it arrives. The page used to
     * fetch it and hand over the whole file as one base64 string, which a long video couldn't
     * survive (several times the file in memory, against a 192 MB heap). Only Facebook's media
     * servers, over https, redirects included; only a photo or video, as the server labels it.
     */
    internal fun fetchAndSave(url: String, isVideo: Boolean) {
        try {
            val address = httpsUrlOn(url, ::isFacebookCdnHost)
            if (address == null) {
                Log.w("Astryxbook", "Download: not an address on Facebook's media servers")
                toast(R.string.download_failed_invalid_data)
                return
            }
            if (isVideo) toast(R.string.download_started)
            runCatching {
                val headers = mutableMapOf("User-Agent" to WebSettings.getDefaultUserAgent(context))
                CookieManager.getInstance().getCookie(address)?.takeIf { it.isNotEmpty() }?.let { headers["Cookie"] = it }
                val connection = openFacebookPage(address, headers, ::isFacebookCdnHost)
                    ?: error("redirected off Facebook's media servers")
                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) error("HTTP ${connection.responseCode}")
                    val type = downloadMimeType(connection.contentType.orEmpty())
                        ?: error("not a photo or video (${connection.contentType})")
                    val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
                        ?: if (type.startsWith("video/")) "mp4" else "jpg"
                    connection.inputStream.use { save(it, type, extension) }
                } finally {
                    connection.disconnect()
                }
            }.onFailure {
                Log.w("Astryxbook", "Download failed (${it.javaClass.simpleName}: ${it.message})")
                toast(if (isVideo) R.string.video_download_unavailable else R.string.failed_to_save_file)
            }
        } finally {
            onFinished()
        }
    }

    /**
     * Writes [input] as it reads it (never whole in memory), named for now, and says so: a video
     * to Movies/Faceboost (gallery), a photo to Downloads. The same file saved earlier in this run
     * of the app (by its SHA-256) isn't kept twice: the new copy goes and the first is pointed at.
     * Throws when it can't be written.
     */
    internal fun save(input: InputStream, mimeType: String, extension: String) {
        val isVideo = mimeType.startsWith("video/")
        val fileName = downloadFileName(Date(), extension)
        val digest = MessageDigest.getInstance("SHA-256")
        val stream = DigestInputStream(input, digest)
        val directory = if (isVideo) Environment.DIRECTORY_MOVIES + "/Faceboost" else Environment.DIRECTORY_DOWNLOADS
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val dir = Environment.getExternalStoragePublicDirectory(directory)
            dir.mkdirs()
            val file = File(dir, fileName)
            val bytes = FileOutputStream(file).use { stream.copyTo(it, COPY_BUFFER) }
            if (isVideo) MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mimeType), null)
            Log.d("Astryxbook", "Download saved: $bytes bytes ($mimeType)")
            toast(if (isVideo) R.string.saved_to_movies else R.string.saved_to_downloads)
            return
        }
        val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val resolver = context.contentResolver
        // DISPLAY_NAME, MIME_TYPE, RELATIVE_PATH and IS_PENDING share their values across MediaStore's collections.
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, directory)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: error("The media store refused a new file")
        val bytes = try {
            resolver.openOutputStream(uri)!!.use { stream.copyTo(it, COPY_BUFFER) }
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        synchronized(savedThisSession) { savedThisSession[hash] }?.let { first ->
            resolver.delete(uri, null, null)
            saved(SavedDownload(first, mimeType, alreadySaved = true))
            return
        }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        synchronized(savedThisSession) { savedThisSession[hash] = uri }
        // Read by the live check (its size, its type).
        Log.d("Astryxbook", "Download saved: $bytes bytes ($mimeType)")
        saved(SavedDownload(uri, mimeType, alreadySaved = false))
    }

    // The page found no file it could download for the video on screen (download_content.js).
    @JavascriptInterface
    @Suppress("unused")
    fun downloadFailed() {
        toast(R.string.video_download_unavailable)
        onFinished()
    }

    private fun saved(download: SavedDownload) {
        if (!DownloadEvents.emit(download)) {
            toast(
                when {
                    download.alreadySaved -> R.string.download_already_saved
                    download.mimeType.startsWith("video/") -> R.string.saved_to_movies
                    else -> R.string.saved_to_downloads
                }
            )
        }
    }

    private fun toast(message: Int) {
        ContextCompat.getMainExecutor(context).execute {
            Toast.makeText(context, context.getString(message), Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        internal val saver = Executors.newSingleThreadExecutor()
        private const val COPY_BUFFER = 64 * 1024
        // Content hash -> the file it was saved as, for this run of the app.
        private val savedThisSession = mutableMapOf<String, Uri>()
    }
}
