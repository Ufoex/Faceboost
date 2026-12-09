package com.astryx.book.utils.jsBridge
import android.util.Log
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.astryx.book.notifications.Posting
import com.astryx.book.utils.AdsHidden
import com.astryx.book.utils.isFacebookWebUrl
import com.eepiemi.materialbook.utils.jsBridge.FACEBOOK_PAGE_ORIGINS
import com.eepiemi.materialbook.utils.jsBridge.MaterialbookSettings
import com.eepiemi.materialbook.utils.jsBridge.ThemeChange
import org.json.JSONObject

// The page object the app's scripts post their one-way calls to (settings button, theme
// colour, video state, Messages layer navigation). Scripts fall back to the old named bridges
// (SettingsBridge, ThemeBridge, PipBridge, ScreenBridge, LayerBridge) when it's missing.
const val PAGE_LISTENER_NAME = "AstryxPage"

/** The page -> app calls a WebView takes; null ones aren't offered to its page at all. */
class PageBridges(
    val settings: MaterialbookSettings? = null,
    val theme: ThemeChange? = null,
    val pip: PipBridge? = null,
    val screen: ScreenBridge? = null,
    val layer: LayerBridge? = null,
    // "Share via…" in Facebook's share sheet: a Facebook link to hand to the Android share sheet.
    val share: ((String) -> Unit)? = null,
    // memory_photos.js: a photo's post (PhotoPost), looked up and answered to the page as JSON.
    val photoPost: ((fbid: String, reply: (String) -> Unit) -> Unit)? = null,
    // story_posting.js: Share to story started posting (true) or failed (false). WebView 83+ only.
    val storyPosting: ((posting: Boolean) -> Unit)? = null,
    // feed_posting.js: a post started posting (null), Facebook said it's posted (POSTED), or it
    // ended unseen (INTERRUPTED). Main view, WebView 83+ only.
    val feedPosting: ((ended: Posting.Outcome?) -> Unit)? = null,
    // copy_post_text.js: a post's text, held down, to put on the clipboard. Main view only.
    val copyText: ((String) -> Unit)? = null,
    // layer_story_viewer.js: a real tap on a story's message box, at a point of the viewport,
    // [width] CSS px wide (StoryReplyTap decides whether it's given). Messages layer only.
    val tapReplyBox: ((x: Double, y: Double, width: Double) -> Unit)? = null,
    // reel_bg_audio.js: keep a reel's sound playing with the screen off (Faceboost).
    val bgAudio: com.eepiemi.materialbook.utils.BackgroundAudioWebView.Bridge? = null,
)

/**
 * Exposes [bridges] to the page the same way as downloads (installDownloadBridge): with
 * WebView's message listener only the main frame of a Facebook/Messenger page can reach them,
 * not iframes or other origins (an ad could otherwise open Settings, set the bar colour, fake
 * a playing video to keep the screen on or move PiP). Older WebViews fall back to the JS
 * interfaces. Messages arrive on the UI thread.
 */
fun installPageBridges(webView: WebView, bridges: PageBridges) {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
        bridges.settings?.let { webView.addJavascriptInterface(it, "SettingsBridge") }
        bridges.theme?.let { webView.addJavascriptInterface(it, "ThemeBridge") }
        bridges.pip?.let { webView.addJavascriptInterface(it, "PipBridge") }
        bridges.screen?.let { webView.addJavascriptInterface(it, "ScreenBridge") }
        bridges.layer?.let { webView.addJavascriptInterface(it, "LayerBridge") }
        bridges.bgAudio?.let { webView.addJavascriptInterface(it, "BgAudioBridge") }
        return
    }
    WebViewCompat.addWebMessageListener(webView, PAGE_LISTENER_NAME, FACEBOOK_PAGE_ORIGINS) { _, message, sourceOrigin, isMainFrame, reply ->
        if (!isMainFrame || !isFacebookWebUrl(sourceOrigin.toString())) return@addWebMessageListener
        val data = message.data ?: return@addWebMessageListener
        // The one call the page waits an answer for.
        val photoPost = bridges.photoPost
        val msg = runCatching { JSONObject(data) }.getOrNull()
        if (photoPost != null && msg?.optString("call") == "photoPost") {
            photoPost(msg.optString("fbid")) { reply.postMessage(it) }
            return@addWebMessageListener
        }
        dispatchPageMessage(data, bridges)
    }
}

/**
 * Runs one page message, `{"call": name, ...}`, on [bridges]. Unknown calls, calls to a bridge
 * this page doesn't have and malformed messages are ignored. Returns whether one ran.
 */
fun dispatchPageMessage(data: String, bridges: PageBridges): Boolean {
    val msg = runCatching { JSONObject(data) }.getOrNull() ?: return false
    when (msg.optString("call")) {
        "openSettings" -> bridges.settings?.onSettingsToggle() ?: return false
        "themeColor" -> bridges.theme?.onThemeColorChanged(msg.optString("color").takeIf { it.isNotEmpty() })
            ?: return false
        "videoState" -> {
            val pip = bridges.pip ?: return false
            // Why the page found no playing video (each video's failing check), for the log.
            msg.optString("why").takeIf { it.isNotEmpty() }?.let { Log.d("AstryxbookPiP", "videoState: not playing ($it)") }
            pip.setVideoState(msg.optBoolean("playing"), msg.optInt("width"), msg.optInt("height"))
        }
        "pipAnomaly" -> bridges.pip?.logPipAnomaly(msg.optString("message")) ?: return false
        "handoff" -> bridges.pip?.onHandoffEvent(msg.optString("event"), msg.optString("data", "{}")) ?: return false
        "pipVideoGone" -> bridges.pip?.onPipVideoGone() ?: return false
        "screenVideoPlaying" -> bridges.screen?.setVideoPlaying(msg.optBoolean("playing")) ?: return false
        "shareLink" -> {
            val share = bridges.share ?: return false
            val url = msg.optString("url")
            if (url.length > MAX_SHARE_URL_LENGTH || !isFacebookWebUrl(url)) return false
            share(url)
        }
        "layerUrl" -> bridges.layer?.onUrlChanged(msg.optString("url").takeIf { it.isNotEmpty() } ?: return false)
            ?: return false
        "storyPosting" -> {
            val storyPosting = bridges.storyPosting ?: return false
            when (msg.optString("state")) {
                "posting" -> storyPosting(true)
                "failed" -> storyPosting(false)
                else -> return false
            }
        }
        "feedPosting" -> {
            val feedPosting = bridges.feedPosting ?: return false
            when (msg.optString("state")) {
                "posting" -> feedPosting(null)
                "posted" -> feedPosting(Posting.Outcome.POSTED)
                "ended" -> feedPosting(Posting.Outcome.INTERRUPTED)
                else -> return false
            }
        }
        "bgAudio" -> bridges.bgAudio?.set(msg.optBoolean("on")) ?: return false
        "copyText" -> {
            val copyText = bridges.copyText ?: return false
            val text = msg.optString("text")
            if (text.isBlank() || text.length > MAX_COPY_TEXT_LENGTH) return false
            copyText(text)
        }
        "tapReplyBox" -> bridges.tapReplyBox?.invoke(msg.optDouble("x"), msg.optDouble("y"), msg.optDouble("width"))
            ?: return false
        // adblock.js: an ad it hid, for the app's count. Any page with the listener may say so.
        "adHidden" -> if (!AdsHidden.count(msg.optString("kind"))) return false
        else -> return false
    }
    return true
}

private const val MAX_SHARE_URL_LENGTH = 2048
// Facebook's own limit on a post's text is 63,206 characters.
private const val MAX_COPY_TEXT_LENGTH = 70_000
