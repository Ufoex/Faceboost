package com.astryx.book.utils.jsBridge
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.eepiemi.materialbook.R
import com.astryx.book.utils.FEED_COMPOSER_PAGE_URL
import com.astryx.book.utils.ShareMediaQueue
import com.astryx.book.utils.StoryMusic
import com.astryx.book.utils.tapPage
import com.astryx.book.utils.ShareTarget
import com.astryx.book.utils.SharedFile
import com.astryx.book.utils.endShare
import com.astryx.book.utils.isFacebookWebUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import com.eepiemi.materialbook.utils.jsBridge.FACEBOOK_PAGE_ORIGINS

// The page object share_media.js asks for the shared files through.
const val SHARE_LISTENER_NAME = "AstryxShare"

private val reader = Executors.newSingleThreadExecutor()

// A story's song being put into Facebook's editor (StoryMusic.apply), on the main thread, as long as
// it takes: not tied to an activity (one created again goes on with the share).
private val songs = CoroutineScope(SupervisorJob() + Dispatchers.Main)

/**
 * Shares since the app started: taps on Home's (a feed share) or a group's composer box, and the
 * composer's loads where Home's box couldn't open it (the live check reads them).
 */
internal object HomeComposer {
    val taps = AtomicInteger()
    val loads = AtomicInteger()
}

/**
 * Hands the files of the share in progress ([ShareMediaQueue]) to share_media.js: only the main
 * frame of a Facebook page can ask, like the other page bridges. A file goes as a header (JSON:
 * name, type) followed by its bytes, as an ArrayBuffer where WebView supports one, else as base64.
 * Without WebView's message listener (WebView older than 83) there's no way to share.
 *
 * Page messages (JSON), each with the share's target (ShareTarget.key): {call: "next"} (one
 * file), {call: "all"} (every file left), {call: "finished"}, {call: "failed", reason}; and, while
 * a feed or group share's files wait, {call: "tap", x, y, width} (a real tap on Home's or the
 * group's composer box, at a point of the visual viewport, [width] CSS px wide; on an auto share, on
 * the composer's Post too),
 * {call: "openComposer", reason} (loads the composer, where Home's box couldn't open it) and, on
 * an auto share, {call: "focus"} (the WebView focused, for the post's text to be typed in). A story
 * of an auto share asks {call: "song", name} for its photo's song: put into Facebook's editor, then
 * answered {song: "ok"} or {song: "failed"}.
 */
fun installShareMediaBridge(webView: WebView, context: Context) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return
    val binary = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)
    val main = Handler(Looper.getMainLooper())
    WebViewCompat.addWebMessageListener(webView, SHARE_LISTENER_NAME, FACEBOOK_PAGE_ORIGINS) { _, message, origin, isMainFrame, reply ->
        if (!isMainFrame || !isFacebookWebUrl(origin.toString())) return@addWebMessageListener
        val msg = message.data?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return@addWebMessageListener
        val target = ShareTarget.ofKey(msg.optString("target"))
        when (msg.optString("call")) {
            "next" -> {
                val file = target?.let { ShareMediaQueue.take(it) }
                if (file == null) reply.postMessage(DONE)
                else sendFiles(reply, listOf(file), binary, main, remaining = ShareMediaQueue.remaining(target))
            }
            "all" -> {
                val files = target?.let { ShareMediaQueue.takeAll(it) }.orEmpty()
                if (files.isEmpty()) reply.postMessage(DONE) else sendFiles(reply, files, binary, main, remaining = 0)
            }
            "finished" -> finishIfDone(context, target)
            // The songs Facebook's music panel got (story_music.js), for the native music picker.
            "music" -> msg.optJSONArray("songs")?.let { StoryMusic.onSongs(msg.optString("query"), it) }
            "song" -> {
                val name = msg.optString("name")
                val song = ShareMediaQueue.songs[name]
                songs.launch {
                    val ok = target == ShareTarget.STORY && ShareMediaQueue.auto && song != null && StoryMusic.apply(song)
                    Log.i("Astryxbook", "Share: ${name}'s song ${if (ok) "put in" else "not put in"}")
                    reply.postMessage(if (ok) "{\"song\":\"ok\"}" else "{\"song\":\"failed\"}")
                }
            }
            // Home's or a group's composer box while the files wait, or the composer's Post once
            // they're in (an auto feed share: the user pressed Share on the native share screen).
            "tap" -> if ((target == ShareTarget.FEED || target == ShareTarget.GROUP) && ShareMediaQueue.pending(target) ||
                target == ShareTarget.FEED && ShareMediaQueue.auto
            ) {
                HomeComposer.taps.incrementAndGet()
                tapPage(webView, msg.optDouble("x"), msg.optDouble("y"), msg.optDouble("width"))
            }
            // The composer's text box (Lexical) takes typed text only in a focused WebView.
            "focus" -> if (target == ShareTarget.FEED && ShareMediaQueue.auto) webView.requestFocus()
            "openComposer" -> if (target == ShareTarget.FEED && ShareMediaQueue.pending(target)) {
                Log.i("Astryxbook", "Share: Home's composer box didn't open the composer (${msg.optString("reason")}): loading it")
                HomeComposer.loads.incrementAndGet()
                webView.loadUrl(FEED_COMPOSER_PAGE_URL)
            }
            "failed" -> {
                Log.w("Astryxbook", "Share: the page didn't take the files (${msg.optString("reason")})")
                val text = if (msg.optString("reason") == "noComposer") R.string.share_media_no_composer
                else R.string.share_media_failed
                Toast.makeText(context, text, Toast.LENGTH_LONG).show()
                ShareMediaQueue.failed()
                endShare(context)
            }
        }
    }
}

private const val DONE = "{\"done\":true}"

// A file goes to the page in pieces of this size, the next read only once the last was posted: a
// file read whole and posted as one message, up to 250 MB for a video (MAX_VIDEO_BYTES), couldn't fit
// in the app's memory (192 MB on the emulator).
private const val CHUNK_BYTES = 4 * 1024 * 1024
// After a file's pieces; "failed" when it couldn't be read whole (the page drops it).
private const val FILE_END = "{\"end\":true}"
private const val FILE_FAILED = "{\"end\":true,\"failed\":true}"

// The header, then each file's pieces and its end, read off the main thread and posted on it one
// at a time.
private fun sendFiles(reply: JavaScriptReplyProxy, files: List<SharedFile>, binary: Boolean, main: Handler, remaining: Int) {
    val header = JSONObject()
        .put("count", files.size)
        .put("remaining", remaining)
        .put("base64", !binary)
        .put("files", JSONArray(files.map { JSONObject().put("name", it.name).put("type", it.mimeType) }))
    reply.postMessage(header.toString())
    reader.execute {
        val buffer = ByteArray(CHUNK_BYTES)
        files.forEach { shared ->
            val whole = runCatching {
                shared.file.inputStream().use { input ->
                    while (true) {
                        val read = input.readFully(buffer)
                        if (read <= 0) break
                        val piece = buffer.copyOf(read)
                        postOnMain(main) {
                            if (binary) reply.postMessage(piece)
                            else reply.postMessage(Base64.encodeToString(piece, Base64.NO_WRAP))
                        }
                    }
                }
            }.onFailure { Log.w("Astryxbook", "Share: couldn't read a copy", it) }.isSuccess
            postOnMain(main) { reply.postMessage(if (whole) FILE_END else FILE_FAILED) }
        }
    }
}

// Fills [buffer] from the stream as far as it goes; the bytes read, 0 at its end.
private fun java.io.InputStream.readFully(buffer: ByteArray): Int {
    var total = 0
    while (total < buffer.size) {
        val read = read(buffer, total, buffer.size - total)
        if (read < 0) break
        total += read
    }
    return total
}

// Runs [post] on the main thread and waits until it has.
private fun postOnMain(main: Handler, post: () -> Unit) {
    val done = CountDownLatch(1)
    main.post {
        try { post() } finally { done.countDown() }
    }
    done.await()
}

// The page is through with the share: drop the copies once nothing's left to offer.
private fun finishIfDone(context: Context, target: ShareTarget?) {
    if (target == null || ShareMediaQueue.remaining(target) == 0) {
        if (ShareMediaQueue.keepFiles) ShareMediaQueue.clear() else endShare(context)
    }
}
