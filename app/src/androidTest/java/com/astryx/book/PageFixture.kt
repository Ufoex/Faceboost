package com.astryx.book
import com.astryx.book.utils.pageScript
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RawRes
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A feed ad's label on m.facebook.com, as adblock.js finds it (its grey). */
const val FEED_AD_LABEL = "<div class='native-text rslh'><span class='f5' style='color:#8a8d91'>Sponsored</span></div>"

/**
 * A fresh WebView showing a test page, driven synchronously from the test thread: the setup the
 * fixed-page tests (`*JsTest`) share. Laid out at [width] x [height] (0 leaves it unlaid-out, like a
 * WebView not yet attached; named apart from the WebView's own width and height, which the setup
 * block below sees first); [interfaces] are added (name to object) before each load;
 * [domStorage] turns DOM storage (sessionStorage) on; with [blockNavigations] the page's own
 * navigations (a script's location.href) are kept in [navigations] instead of loaded.
 */
class PageFixture(
    private val width: Int = 0,
    private val height: Int = 0,
    private val domStorage: Boolean = false,
    private val interfaces: Map<String, Any> = emptyMap(),
    private val blockNavigations: Boolean = false,
) {
    /** The addresses the page navigated to, with [blockNavigations]. */
    val navigations: MutableList<String> = Collections.synchronizedList(mutableListOf())

    lateinit var webView: WebView
        private set

    val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** Loads [html] at [url] in a new WebView (after [setUp] on it) and waits until it has finished. */
    fun load(url: String, html: String, setUp: (WebView) -> Unit = {}) {
        val latch = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView = WebView(context).apply {
                settings.javaScriptEnabled = true
                if (domStorage) settings.domStorageEnabled = true
                if (this@PageFixture.width > 0 && this@PageFixture.height > 0) {
                    layout(0, 0, this@PageFixture.width, this@PageFixture.height)
                }
                interfaces.forEach { (name, bridge) -> addJavascriptInterface(bridge, name) }
                setUp(this)
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        latch.countDown()
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!blockNavigations) return false
                        navigations.add(request.url.toString())
                        return true
                    }
                }
                loadDataWithBaseURL(url, html, "text/html", "UTF-8", null)
            }
        }
        assertTrue("page never finished loading", latch.await(10, TimeUnit.SECONDS))
    }

    /** [js]'s result, as evaluateJavascript gives it (a JSON value; "null" when there's none). */
    fun eval(js: String): String {
        var result: String? = null
        val latch = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            webView.evaluateJavascript(js) { result = it; latch.countDown() }
        }
        assertTrue("evaluateJavascript never returned", latch.await(10, TimeUnit.SECONDS))
        return result ?: "null"
    }

    /** A page script bundled in the app (res/raw). */
    fun script(@RawRes id: Int): String =
        context.resources.pageScript(id)

    /** Runs the bundled page script [id] on the page. */
    fun run(@RawRes id: Int): String = eval(script(id))

    /**
     * Runs scripts.js's desktop/feed identifiers and Back handler (backHandlerNB) on the page: the
     * script up to its first block that doesn't belong to them.
     */
    fun runBackHandler(): String {
        val all = script(com.eepiemi.materialbook.R.raw.scripts)
        val end = all.indexOf("// Enable press and hold")
        assertTrue("back handler block not found in scripts.js", end > 0)
        return eval(all.substring(0, end))
    }

    /**
     * Replaces the page's IntersectionObserver with a stub (a test WebView isn't rendered, so real
     * observers wouldn't fire): each one is kept in `window.__ios` with its options (`opts`) and
     * the elements it observes (`targets`), and `window.__deliver(i, id, ratio)` gives observer i
     * one entry for the element with that id.
     */
    fun stubIntersectionObserver(): String = eval(
        """
        window.__ios = [];
        window.IntersectionObserver = function(cb, opts) { this.cb = cb; this.opts = opts || {}; this.targets = []; window.__ios.push(this); };
        IntersectionObserver.prototype.observe = function(t) { this.targets.push(t); };
        IntersectionObserver.prototype.unobserve = function(t) { this.targets = this.targets.filter(function(x) { return x !== t; }); };
        IntersectionObserver.prototype.disconnect = function() { this.targets = []; };
        window.__deliver = function(i, id, ratio) {
          var o = window.__ios[i], t = document.getElementById(id);
          o.cb.call(o, [{ target: t, intersectionRatio: ratio, isIntersecting: ratio > 0,
            rootBounds: null, boundingClientRect: t.getBoundingClientRect(), time: 1 }], o);
        };
        1
        """.trimIndent()
    )

    /**
     * The app's AstryxPage listener (installPageBridges) as a stub: each call the page posts is
     * kept, parsed, in `window.__pageCalls`.
     */
    fun stubPageCalls(): String = eval(
        "window.__pageCalls = [];" +
            "window.AstryxPage = { postMessage: function (message) { window.__pageCalls.push(JSON.parse(message)); } }; 1"
    )

    /** The page calls [stubPageCalls] got, as "call state" each ([field]'s value), comma-separated (JSON-quoted). */
    fun pageCalls(field: String = "state"): String =
        eval("window.__pageCalls.map(function (c) { return c.call + ' ' + c.$field; }).join(', ')")

    /** Whether [check] became true within [ms], checked every [everyMs]. */
    fun waitFor(ms: Long = 5_000, everyMs: Long = 100, check: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < until) {
            if (check()) return true
            Thread.sleep(everyMs)
        }
        return false
    }
}
