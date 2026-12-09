package com.astryx.book
import android.app.Instrumentation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.eepiemi.materialbook.R
import com.eepiemi.materialbook.data.local.SettingsDataStore
import com.astryx.book.notifications.FacebookCounts
import com.astryx.book.notifications.FacebookCountsWorker
import com.astryx.book.notifications.Posting
import com.astryx.book.utils.AdsHidden
import com.astryx.book.utils.KeepScreenOn
import com.astryx.book.utils.OWN_PROFILE_URL
import com.astryx.book.utils.ShareMediaQueue
import com.astryx.book.utils.ShareTarget
import com.astryx.book.utils.StoryBackgrounds
import com.astryx.book.utils.StoryTextLayer
import com.astryx.book.utils.StoryMusic
import com.astryx.book.ui.screens.MusicChoice
import com.astryx.book.ui.screens.NativeShare
import com.astryx.book.ui.screens.shareMediaScript
import com.astryx.book.utils.jsBridge.HomeComposer
import com.astryx.book.utils.TextZoom
import com.astryx.book.utils.adsPixelBlocks
import com.astryx.book.utils.lookUpPhotoPost
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.json.JSONObject
import org.junit.runner.RunWith
import kotlin.math.abs
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * The app against today's real Facebook, logged in: catches Facebook changing the pages our
 * scripts rely on, which the tests on fixed test pages can't. Needs a device where the debug app
 * is logged in to Facebook, so it runs only when asked (`-e canary true`), never in the CI
 * checks. `facebook-canary.yml` runs it daily on GitHub, logged in to a test account with the
 * session cookies in the FB_TEST_COOKIES secret (passed base64-encoded as `-e fbCookies`);
 * `tools/canary.ps1` runs it on an emulator that is logged in already.
 *
 * Nothing here posts or shares: the share and story checks stop at the open editor, and the app
 * is closed with the draft unsent.
 */
@RunWith(AndroidJUnit4::class)
class LiveFacebookCanaryTest {

    private val app = AppHarness()

    @Before
    fun setUp() {
        assumeTrue(
            "Live Facebook checks run only with -e canary true",
            InstrumentationRegistry.getArguments().getString("canary") == "true"
        )
        InstrumentationRegistry.getArguments().getString("fbCookies")?.let { logIn(it) }
        val cookie = runCatching { CookieManager.getInstance().getCookie("https://m.facebook.com") }.getOrNull()
        assertTrue("Not logged in to Facebook: log in in the debug app first", cookie?.contains("c_user=") == true)
        File(app.context.filesDir, "datastore").deleteRecursively()
        runBlocking { SettingsDataStore(app.context).setPipEnabled(true) }
        dropPipNarrowViewportCookie()
        // With the screen off the app's WebView is never created (it's made during layout).
        app.shell("input keyevent KEYCODE_WAKEUP")
    }

    // PiP can leave a host-only vpd cookie with the PiP window's size on m.facebook.com, which
    // shadows the .facebook.com one and lays pages out PiP-narrow (CLAUDE.md): the app tests' PiP
    // runs leave one on a shared emulator, and on the narrow Home the first story-sized card was
    // someone's story, not Create story. Removed (only the host-only one), and noted, so the checks
    // see Facebook's normal layout.
    private fun dropPipNarrowViewportCookie() {
        val manager = CookieManager.getInstance()
        val vpds = manager.getCookie("https://m.facebook.com").orEmpty().split(';').count { it.trim().startsWith("vpd=") }
        if (vpds < 2) return
        note("a second (host-only) vpd cookie was on m.facebook.com, as PiP leaves: removed before the checks")
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            manager.setCookie("https://m.facebook.com", "vpd=; Max-Age=0; Path=/")
            manager.flush()
        }
    }

    @After
    fun tearDown() {
        app.finish()
        ShareMediaQueue.noPress = false
        ShareMediaQueue.clear()
        NativeShareController.clear()
        runBlocking {
            SettingsDataStore(app.context).setPipEnabled(false)
            SettingsDataStore(app.context).setMessagesDesktop(false)
        }
    }

    private fun eval(js: String) = app.eval(js)

    // The video PiP would take plays on for [ms], by pip_video_detector.js's idea of playing.
    private fun playsOnFor(ms: Long): Boolean {
        val before = eval(DETECTED_PLAYING_TIME_JS).toDoubleOrNull() ?: return false
        if (before < 0) return false
        Thread.sleep(ms)
        return (eval(DETECTED_PLAYING_TIME_JS).toDoubleOrNull() ?: return false) > before
    }

    // The app's log lines under [tag], without the line prefixes.
    private fun logLines(tag: String): List<String> =
        app.shell("logcat -d -s $tag:D").filter { "$tag: " in it }.map { it.substringAfter("$tag: ") }

    // A note in the run's output for a check that passed only after working around something: am
    // instrument prints a status's stream text (the workflow turns these into warnings), and logcat
    // has it under AstryxbookCanary.
    private fun note(message: String) = report(NOTE_PREFIX, message)

    // A part no run can check (FORK_CHANGES' Testing): Facebook never shows it to the test account,
    // or it needs what GitHub's run lacks. Only in the run's output, not a warning: the same words
    // every day said nothing new and buried the warnings that did.
    private fun untestable(message: String) = report(UNTESTABLE_PREFIX, message)

    // A part of a check that had nothing to check this run, though Facebook usually gives it
    // something (no ad came, say): a warning on the run like a note, and facebook-canary.yml opens
    // an issue when the same [key] goes unchecked several runs in a row. Never for a page that no
    // longer looks as the app expects: that fails.
    private fun gap(key: String, message: String) = report(GAP_PREFIX, "[$key] $message")

    private fun report(prefix: String, message: String) {
        Log.w("AstryxbookCanary", message)
        InstrumentationRegistry.getInstrumentation().sendStatus(NOTE_STATUS, Bundle().apply {
            putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\n$prefix$message\n")
        })
    }

    // The app's last PiP log lines (AstryxbookPiP: video states, PiP params), for a failure message.
    private fun pipLog(): String = runCatching {
        logLines("AstryxbookPiP").takeLast(8).joinToString(" | ")
    }.getOrDefault("unreadable")

    // Whether the PiP params the app sent last had auto-enter on (MainActivity logs each), null if
    // it sent none.
    private fun lastAutoEnter(): Boolean? = runCatching {
        logLines("AstryxbookPiP").lastOrNull { "PictureInPictureParams: autoEnter=" in it || "reapplyPipParams: autoEnter=" in it }
            ?.substringAfter("autoEnter=")?.startsWith("true")
    }.getOrNull()

    // What the app has on screen, for a failure message when the page can't be read: its WebViews
    // and whether it lost a renderer (RendererGoneClient). Nothing of the page or the account.
    private fun appState(): String {
        val webViews = runCatching { app.webViews().size.toString() }.getOrElse { it.javaClass.simpleName }
        val activity = app.activity()?.let { if (it.isFinishing) "finishing" else "on screen" } ?: "none in front"
        // What the window holds instead, when there's no WebView: its views' classes, a few deep.
        val views = runCatching {
            app.onActivity { a ->
                val names = mutableListOf<String>()
                fun walk(v: android.view.View, depth: Int) {
                    if (names.size >= 25) return
                    names += "${"-".repeat(depth)}${v.javaClass.simpleName}${if (v.isShown) "" else "(hidden)"}"
                    if (v is android.view.ViewGroup && depth < 6) for (i in 0 until v.childCount) walk(v.getChildAt(i), depth + 1)
                }
                walk(a.window.decorView, 0)
                names.joinToString(" ")
            }
        }.getOrElse { it.javaClass.simpleName }
        val renderer = runCatching { logLines("Astryxbook").filter { "renderer gone" in it } }.getOrDefault(emptyList())
        // Awake, Asleep or Dozing: no WebView is made with the screen off.
        val screen = runCatching { app.shell("dumpsys power").firstOrNull { "mWakefulness=" in it }?.substringAfter("=")?.trim() }
            .getOrNull() ?: "?"
        return "webViews=$webViews activity=$activity screen=$screen views=[$views] renderer lost: ${renderer.joinToString(" | ").ifEmpty { "no" }}"
    }

    // The page showing what [js] checks for, or a failure ([message]). Facebook's pages sometimes stay
    // blank on GitHub's emulator for good (only their shell: Home at /?wtsid=…, three runs on
    // 2026-10-25; the public reel, "title=Facebook buttons=0", 2026-10-28): reloaded once then, with a
    // note, before the check fails.
    private fun awaitFeed() = awaitPage("the feed never loaded", FEED_SHOWN_JS)

    private fun awaitPage(message: String, js: String) {
        if (app.waitFor(30_000) { eval(js) == "true" }) return
        note("$message within 30 s (${pageShape()}): reloaded once")
        eval("location.reload(); 1")
        Thread.sleep(2000)
        assertTrue({ "$message, even after a reload (${pageShape()})" }, app.waitFor(30_000) { eval(js) == "true" })
    }

    // The page's shape, or the app's state when there's no page to read.
    private fun pageShape(): String = runCatching { eval(PAGE_SHAPE_JS) }.getOrElse { "no page (${appState()})" }

    // The session cookies ("c_user=...; xs=...; ..."), base64-encoded, into the app's WebView.
    private fun logIn(encoded: String) {
        val cookies = String(Base64.decode(encoded, Base64.DEFAULT)).split(';').map { it.trim() }.filter { '=' in it }
        val manager = CookieManager.getInstance()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            cookies.forEach { manager.setCookie("https://www.facebook.com", "$it; Domain=.facebook.com; Path=/; Secure") }
            manager.flush()
        }
    }

    // Home, with its feed drawn and the app's scripts run on it (a while after the feed shows on
    // GitHub's emulator: checks that read their state at once failed there, 2026-10-30).
    private fun openFeed() {
        open("https://m.facebook.com/")
        awaitFeed()
        assertTrue({ "the app's scripts never ran on the feed (${pageShape()})" }, app.waitFor(30_000) {
            eval("typeof window.backHandlerNB") == "\"function\""
        })
    }

    // [url] in the main view as the app opens a link (loadUrl): a page Back stops at, unlike one a
    // script opens by location.href without a tap (Chromium's history intervention skips those).
    private fun loadInMain(url: String) {
        val main = app.mainWebView()
        app.onActivity { main.loadUrl(url) }
    }

    // The main view's history: each page's address now and as it was loaded, and the current one.
    private class History(val urls: List<String>, val loadedUrls: List<String>, val current: Int) {
        // For a failure: the pages' paths, the current one marked, and where a redirect took one
        // (its address as loaded, "<-" before it).
        override fun toString() = urls.mapIndexed { i, u ->
            val loaded = loadedUrls.getOrElse(i) { u }
            (if (i == current) "*" else "") + shortPath(u) + (if (shortPath(loaded) != shortPath(u)) "<-" + shortPath(loaded) else "")
        }.joinToString(" ")
    }

    private fun mainHistory(): History {
        val main = app.mainWebView()
        return app.onActivity {
            val list = main.copyBackForwardList()
            val items = (0 until list.size).map { list.getItemAtIndex(it) }
            History(items.map { it.url.orEmpty() }, items.map { it.originalUrl.orEmpty() }, list.currentIndex)
        }
    }

    // The main view's page is the web fallback of Facebook's redirect to its app (intent://).
    private fun loadedFromIntentFallback(): Boolean =
        mainHistory().let { it.loadedUrls.getOrElse(it.current) { "" } }.contains("from_intent_redirect=1")

    // Down most of a screen, then [settleMs] for what the page loads as it scrolls.
    private fun scrollDown(settleMs: Long = 2000) {
        eval("window.scrollBy(0, Math.round(window.innerHeight * 0.9)); 1")
        Thread.sleep(settleMs)
    }

    // A public Page (NASA's) opened as a link from the feed ([onFeed] run there first).
    private fun openPublicPage(onFeed: () -> Unit = {}) =
        openFromFeed(PUBLIC_PAGE_URL, "the public Page", "/^\\/(NASA|profile\\.php)/.test(location.pathname)", onFeed)

    // [url] opened as a link from the feed ([onFeed] run there first), drawn once [atPageJs] holds.
    private fun openFromFeed(url: String, what: String, atPageJs: String, onFeed: () -> Unit = {}) {
        openFeed()
        onFeed()
        loadInMain(url)
        awaitPage("$what never loaded", "$atPageJs && $FEED_SHOWN_JS")
    }

    // The public photo's page in the main view, opened from the feed or from the page already there.
    private fun openPublicPhoto(fromFeed: Boolean = true) {
        if (fromFeed) openFeed()
        loadInMain(PUBLIC_PHOTO_URL)
        awaitPage("the public photo never loaded", PHOTO_PAGE_SHOWN_JS)
    }

    private fun startApp() {
        app.start()
        assertTrue("the app's WebView never appeared", app.waitFor { app.webViews().isNotEmpty() })
    }

    private fun open(url: String) {
        startApp()
        assertTrue("Facebook never loaded", app.waitFor(30_000) { eval("location.hostname") == "\"m.facebook.com\"" })
        // A session Facebook ended shows its logged-out Home ("Facebook - log in or sign up", at /,
        // with Log in and Create account buttons but no password box; 2026-10-27) and drops the
        // login cookie, so the page's own title and the cookie are read too, once it has loaded.
        app.waitFor(10_000) { eval("document.readyState") == "\"complete\"" }
        val loginCookie = CookieManager.getInstance().getCookie("https://m.facebook.com")?.contains("c_user=") == true
        val loginPage = eval(
            "location.pathname.indexOf('/login') === 0 || !!document.querySelector('input[name=\"pass\"]') || " +
                "/log in/i.test(document.title)"
        ) == "true"
        if (!loginCookie || loginPage) fail("Facebook session expired: log in again (FB_TEST_COOKIES) (${pageShape()})")
        // Not done until [url]'s own page has replaced the start page (or, for a Messages link, the
        // layer has opened over it): the start page goes on answering until then, and a check that
        // read it (Home's feed is on it too) lost what it had marked there, or sent a script as the
        // page was replaced, which no page answers (the copy-text check, 2026-11-13).
        val startPage = eval(DOCUMENT_JS)
        eval("location.href = '$url'; 1")
        assertTrue({ "${shortPath(url)} never opened: the app's start page stayed (${pageShape()})" }, app.waitFor(30_000) {
            app.layerWebView() != null || app.evalWithin(3_000, DOCUMENT_JS).let { it != null && it != startPage }
        })
    }

    // The Reels tab with a reel playing. The test account on GitHub gets "Content not found" for
    // the Reels tab (no reels for it there): a public reel, opened by its address, is used instead.
    private fun openPlayingReel() {
        open("https://m.facebook.com/reels/")
        // A public reel when the tab has none to show, by 20 s: "Content not found" (which came
        // later than that once, 2026-10-25, failing the check on /reels/), or no video yet.
        // It also came after a video had shown for a moment (2026-11-11): looked for again while
        // waiting for the reel to play.
        val noReels = "document.title === 'Content not found' || !document.querySelector('video')"
        app.waitFor(20_000) { eval("document.title === 'Content not found' || !!document.querySelector('video')") == "true" }
        var playing = eval(noReels) != "true" && app.waitFor(30_000) { eval("($noReels) || $PLAYING_JS") == "true" } &&
            eval(PLAYING_JS) == "true"
        // And once after its reel had played for a few seconds, in the middle of the PiP check
        // (2026-11-11, the account's Reels tab unsteady after a day of many runs): the tab's reel
        // counts only if it's still there a moment on.
        if (playing) {
            Thread.sleep(REELS_TAB_SETTLE_MS)
            playing = eval(noReels) != "true"
        }
        if (!playing && eval(noReels) == "true") {
            eval("location.href = '$PUBLIC_REEL_URL'; 1")
            Thread.sleep(3000)
            awaitPage("the public reel never showed its video", "!!document.querySelector('video')")
            playing = app.waitFor(30_000) { eval("!!document.querySelector('video') && $PLAYING_JS") == "true" }
        }
        if (!playing) {
            // Facebook's autoplay may not start on a slow emulator (GitHub's draws in software):
            // started as a tap would, then given time again.
            eval("(function (v) { if (v) { v.muted = true; var p = v.play(); if (p && p.catch) p.catch(function () {}); } })(document.querySelector('video')); 1")
            playing = app.waitFor(30_000) { eval(PLAYING_JS) == "true" }
        }
        if (!playing) fail("no reel played on /reels/ (${runCatching { eval(VIDEO_STATE_JS) }.getOrDefault("")}; ${pageShape()})")
    }

    @Test
    fun theReelsSettingsGear_isShown_clearOfFacebooksTabBar() {
        // scripts.js's gear on a reel page (no header for the main one), below Facebook's tab bar
        // when that's above the reel: on the phone's Reels tab it sat on Marketplace
        // (ReelsSettingsButtonJsTest).
        openPlayingReel()
        val gear = "document.getElementById('custom-settings-btn-reels')"
        assertTrue({ "no Settings gear on the reel page (${pageShape()})" }, app.waitFor(10_000) {
            eval("!!$gear && $gear.getClientRects().length > 0") == "true"
        })
        if (eval("!!document.querySelector('div[role=tablist] [role=tab]')") != "true") {
            // The test account's reel page never has it (its Reels tab shows "Content not found"):
            // a gap every run would open the "parts unchecked" issue for nothing.
            untestable("no tab bar above the reel for the test account: the gear's place below it wasn't checked")
            return
        }
        assertEquals("the reel page's Settings gear is on a tab of Facebook's tab bar (${pageShape()})", "true", eval(
            "(function (g) { return [].every.call(document.querySelectorAll('div[role=tablist] [role=tab]'), function (t) {" +
                " var r = t.getBoundingClientRect(); return g.top >= r.bottom || g.bottom <= r.top || g.left >= r.right || g.right <= r.left; }); })" +
                "($gear.getBoundingClientRect())"
        ))
    }

    @Test
    fun aReel_keepsPlayingInPip() {
        openPlayingReel()
        assertTrue(
            "the reels' containers (div.vertically-snappable, adblock.js) are gone",
            eval("!!document.querySelector('div.vertically-snappable')") == "true"
        )
        // Reels start muted, and a muted video opens no PiP: unmuted as a tap on the sound would.
        eval("document.querySelector('video').muted = false; 1")
        // The app's scripts run once the page has loaded: PiP needs pip_video_detector.js's video.
        assertTrue("pip_video_detector.js never found the playing reel", app.waitFor(30_000) {
            eval("!!window.__astryxLastActiveVideo && !window.__astryxLastActiveVideo.paused") == "true"
        })
        // Unmuted, the reel buffers for a moment (readyState 2, seen on GitHub's emulator), and
        // pip_video_detector.js counts a buffering video as playing only for 2 s after it last
        // played. Home waits until the reel has played on, as the detector counts it.
        if (!app.waitFor(30_000) { playsOnFor(1000) }) {
            fail("the reel never played on after it was unmuted (buffering, paused or muted again), so Home " +
                "was never pressed (${eval(VIDEO_STATE_JS)}; the app's PiP log: ${pipLog()})")
        }

        // Home, as the user leaves the app: Android 12+ enters PiP by itself (auto-enter). The reel
        // can still stop in the instant before Home, or buffer past the detector's 2 s (issue 66):
        // the app then turns auto-enter off and rightly opens no PiP, and gets one more try, noted in
        // the run's output. A Home with auto-enter on and no PiP fails.
        app.pressHome()
        var inPip = app.waitFor { app.isInPip() }
        if (!inPip && lastAutoEnter() == false) {
            note("Home needed a retry: the app had turned PiP's auto-enter off just before Home (the reel " +
                "stopped or buffered). The app's PiP log: ${pipLog()}")
            app.start()
            eval(PLAY_DETECTED_JS)
            if (!app.waitFor(30_000) { playsOnFor(1000) }) {
                fail("the reel stopped before Home and never played on again (${eval(VIDEO_STATE_JS)}; " +
                    "the app's PiP log: ${pipLog()})")
            }
            app.pressHome()
            inPip = app.waitFor { app.isInPip() }
        }
        assertTrue("the playing reel never went to PiP on Home (the app's PiP log: ${pipLog()})", inPip)
        assertTrue("focus mode never ran", app.waitFor { eval("document.body.hasAttribute('data-astryx-pip-active')") == "true" })
        Thread.sleep(3000) // Facebook re-wraps and pauses the video in the first seconds of PiP
        assertEquals(
            "the PiP video has hidden ancestors (a black PiP window)", "0",
            eval(MainActivityPipTest.HIDDEN_ANCESTORS_JS.replace("VIDEO", "document.querySelector('[data-astryx-pip-video]')"))
        )
        assertEquals(
            "the PiP video has no size (a black PiP window)", "true",
            eval("(function () { var r = document.querySelector('[data-astryx-pip-video]').getBoundingClientRect(); return r.width > 0 && r.height > 0; })()")
        )
        assertTrue("the reel stopped playing in PiP", app.waitFor(5_000) {
            eval(PLAYING_JS.replace("document.querySelector('video')", "document.querySelector('[data-astryx-pip-video]')")) == "true"
        })

        app.leavePip()
        assertTrue("focus mode was never restored", app.waitFor { eval("document.body.hasAttribute('data-astryx-pip-active')") == "false" })
        // In PiP Facebook can write the PiP window's size into a host-only vpd cookie, which laid
        // later pages out PiP-narrow: the app drops it as it comes back (MainActivity.dropPipViewportCookie).
        assertTrue({ "a PiP-narrow vpd cookie outlived PiP (${eval(VPD_WIDTHS_JS)})" }, app.waitFor(10_000) {
            eval(NO_NARROW_VPD_JS) == "true"
        })
    }

    @Test
    fun aReelsComments_keepItsSoundPlaying_andBackPicksTheReelUpThere() {
        // reel_comments_audio.js: the comment button of a playing, unmuted reel plays the reel's sound
        // (its stream's audio track, fetched and decoded) while Facebook shows the comments (it removes the reel's
        // <video>); Back hands the sound back to the reel that comes back, in step with it. Twice.
        openPlayingReel()
        // Reels start muted, and a muted reel has no sound to keep: unmuted as a tap on the sound would.
        eval("document.querySelector('video').muted = false; 1")
        assertTrue("reel_comments_audio.js never ran", app.waitFor(30_000) { eval("!!window.__astryxReelCommentsAudio") == "true" })
        assertEquals("the reel's comment button lost its icon (U+F0379): reel_comments_audio.js then finds it only by its " +
            "English label (${pageShape()})", "true",
            eval("(function (b) { return !!b && window.__astryxReelCommentsAudio.hasCommentIcon(b); })($REEL_COMMENT_BUTTON_JS)"))
        assertEquals("the reel's player lists no audio track in data-extra: reel_comments_audio.js then plays its MP4's " +
            "sound, quieter than the reel's (${pageShape()})", "true",
            eval("(function (p) { return !!p && window.__astryxReelCommentsAudio.soundUrl(p) !== p.getAttribute('data-video-url'); })" +
                "(document.querySelector('video').closest('[data-video-url]'))"))
        // Its index (sidx), by which a long sound is first played from a slice of it. The track is
        // fetched whole; fetch [n] ([n] the try: a late answer to an earlier one is left out) says
        // how far it got in window.__canaryGot.
        fun fetchIndex(n: Int) = eval("window.__canaryTry = $n; window.__canaryIndex = 'pending'; window.__canaryGot = 'no answer';" +
            " (function (a, p) { fetch(a.soundUrl(p)).then(function (r) {" +
            " if (window.__canaryTry === $n) window.__canaryGot = 'answered ' + r.status + ', ' + (r.headers.get('content-length') || '?') + ' bytes';" +
            " return r.arrayBuffer(); }).then(function (d) { if (window.__canaryTry !== $n) return;" +
            " var f = a.fragments(d); window.__canaryIndex = f ? 'fragments=' + f.list.length : 'none'; }," +
            " function (e) { if (window.__canaryTry === $n) window.__canaryIndex = 'failed: ' + e; }); })(window.__astryxReelCommentsAudio," +
            " document.querySelector('video').closest('[data-video-url]')); 1")
        fun indexCame() = app.waitFor(20_000) { eval("window.__canaryIndex !== 'pending'") == "true" }
        fetchIndex(1)
        // Fetched once more when the first fetch stalls (the 2026-11-17 daily run: nothing in 20 s,
        // and fine when run again).
        if (!indexCame()) {
            val first = eval("window.__canaryGot")
            fetchIndex(2)
            assertTrue({ "the reel's audio track never came, fetched twice (the first: $first; the second: " +
                "${eval("window.__canaryGot")})" }, indexCame())
            note("the reel's audio track came only when fetched again (the first fetch: $first)")
        }
        val index = eval("window.__canaryIndex").removeSurrounding("\"")
        assertTrue("the reel's audio track has no index of its fragments (sidx): reel_comments_audio.js then decodes a long " +
            "sound whole before playing it, a break going into the comments ($index)",
            (index.removePrefix("fragments=").toIntOrNull() ?: 0) > 1)
        val reelPath = eval("location.pathname").removeSurrounding("\"")
        // Loaded whole first, as a reel watched for a while is: Facebook then brings it back from its
        // memory, where the reel moved too early stopped at its start again (a long reel isn't).
        val loaded = "(function (v) { var b = v.buffered; return b.length > 0 && b.start(0) <= 0.5 && b.end(0) >= v.duration - 0.1; })" +
            "(document.querySelector('video'))"
        app.waitFor(30_000) { eval(loaded) == "true" }
        reelCommentsAndBack(reelPath)
        // Again: Facebook brings the reel back in the same <video>, which Web Audio takes only once,
        // and a second Back heard the reel along with the sound (v1.39.2-v1.39.7, on the phone).
        reelCommentsAndBack(reelPath)

        // And it plays on through its end, from its start again: moved before Facebook had loaded its
        // start, the reel stopped there for good (v1.39.2-v1.39.4). Taken near its end once loaded.
        if (!app.waitFor(30_000) { eval(loaded) == "true" }) {
            // Its start missing is how it stopped; loaded from its start but not to its end, a long reel.
            assertEquals("the reel back has its start missing: it stops there when it starts again (${eval(VIDEO_STATE_JS)})",
                "true", eval("(function (b) { return b.length > 0 && b.start(0) <= 0.5; })(document.querySelector('video').buffered)"))
            gap("reel-comments-loop", "the reel back never loaded whole in 30 s (${eval(VIDEO_STATE_JS)}): its start again wasn't checked")
            return
        }
        eval("(function (v) { v.currentTime = v.duration - 1.5; })(document.querySelector('video')); 1")
        assertTrue({ "the reel back stopped at its start again (${eval(VIDEO_STATE_JS)})" }, app.waitFor(20_000) {
            eval("(function (v) { return !v.paused && v.currentTime > 1 && v.currentTime < 10; })(document.querySelector('video'))") == "true"
        })
    }

    // A tap on the playing reel's comment button a few seconds into it, the reel's sound in the
    // comments from there, then Back: the sound handed back to the reel at its position, never heard
    // along with the reel (Back's reel silenced until then).
    private fun reelCommentsAndBack(reelPath: String) {
        // A few seconds in, so a sound that starts again from 0 shows (v1.39.0's did: Facebook sets
        // the reel back to 0 as it removes it).
        eval("(function (v) { if (v.currentTime < 4 || v.duration - v.currentTime < 12) v.currentTime = 5; })(document.querySelector('video')); 1")
        Thread.sleep(1000)
        val reelAtTap = eval("document.querySelector('video').currentTime").toDouble()
        assertTrue("no comment button on the reel on screen", app.tapOn(app.mainWebView(), REEL_COMMENT_BUTTON_JS, scroll = false))
        // A tap soon after Back was missed now and then (the comments never opened, either script).
        if (!app.waitFor(8_000) { eval("location.pathname !== '$reelPath'") == "true" }) {
            note("the reel's comment button needed a second tap")
            assertTrue("no comment button on the reel on screen", app.tapOn(app.mainWebView(), REEL_COMMENT_BUTTON_JS, scroll = false))
        }
        assertTrue({ "the comments opened without the reel's sound (${eval(VIDEO_STATE_JS)}; ${pageShape()})" }, app.waitFor(20_000) {
            eval("location.pathname !== '$reelPath' && $REEL_COMMENTS_SOUND_JS > 0") == "true"
        })
        val soundAt = eval(REEL_COMMENTS_SOUND_JS).toDouble()
        assertTrue("the sound started at $soundAt s, not where the reel was ($reelAtTap s)", soundAt >= reelAtTap - 0.5)
        assertTrue("the reel's sound stopped in the comments", app.waitFor(10_000) {
            eval(REEL_COMMENTS_SOUND_JS).toDouble().let { it > soundAt || it in 0.0..1.0 }
        })

        val backAt = eval(REEL_COMMENTS_SOUND_JS).toDouble()
        app.pressBack()
        // The sound plays on while Facebook loads the reel again (up to 9 s on the emulator), and
        // until the reel plays in step with it (20 s at most).
        var heardTwice = ""
        assertTrue({ "Back from the comments didn't hand the sound back to the reel, playing (${eval(VIDEO_STATE_JS)}; " +
            "the sound at ${eval(REEL_COMMENTS_SOUND_JS)} s)" }, app.waitFor(40_000) {
            if (heardTwice.isEmpty() && eval(REEL_HEARD_WITH_SOUND_JS) == "true") heardTwice = eval(VIDEO_STATE_JS)
            eval("location.pathname === '$reelPath' && $REEL_COMMENTS_SOUND_JS < 0 && $PLAYING_JS") == "true"
        })
        assertEquals("the reel back was heard along with the comments' sound", "", heardTwice)
        assertEquals("the reel back was left muted", "false", eval("document.querySelector('video').muted"))
        val reelAt = eval("(function (v) { return v.duration - v.currentTime < 2 ? -1 : v.currentTime; })(document.querySelector('video'))").toDouble()
        // -1: the sound was at the reel's end, which starts it again.
        assertTrue("the reel came back at $reelAt s, not where the sound was ($backAt s)", reelAt < 0 || reelAt >= backAt - 1)
    }

    // [count] plain pictures of [width] x [height], each its own colour, shared to the app's [alias]
    // (ShareToFeed, ...) as the share sheet would (several: SEND_MULTIPLE): served through the app's
    // own FileProvider. Story and Feed show the app's share screen first: its Edit in Facebook goes on
    // to Facebook's own editor or composer, unless [edit] is false.
    private fun sharePictures(
        alias: String,
        count: Int = 1,
        width: Int = 64,
        height: Int = 64,
        edit: Boolean = alias == "ShareToStory" || alias == "ShareToFeed",
    ) {
        val uris = ArrayList((1..count).map { n ->
            app.servedUri(app.servedFile("canary$n.png", app.picture(width, height, Color.rgb(30 * n, 120, 200))))
        })
        val share = if (count == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        app.start(
            share.setComponent(ComponentName(app.context.packageName, "com.eepiemi.materialbook.$alias"))
                .setType("image/png")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
        if (edit) app.editInFacebook()
    }

    // A picture shared to [alias] and, on the app's share screen, changed by [change] and shared (an
    // auto share): share_media.js finds Facebook's own Share or Post and presses nothing
    // (ShareMediaQueue.noPress, made sure of in the page's script before Share: the checks never post).
    // [prepare] runs on the test thread first (steps that wait on the page, the music picker's).
    private fun shareFromTheShareScreen(
        alias: String, width: Int = 64, height: Int = 64, count: Int = 1, prepare: (NativeShare) -> Unit = {}, change: (NativeShare) -> Unit,
    ) {
        ShareMediaQueue.noPress = true
        sharePictures(alias, count, width, height, edit = false)
        val shared = app.nativeShare()
        prepare(shared)
        assertTrue("the share's script would press Facebook's Share (ShareMediaQueue.noPress)",
            shareMediaScript(app.context.resources, shared.target).contains("window.__astryxShareNoPress = true;"))
        app.onActivity {
            change(shared)
            it.nativeShare.onShare()
        }
    }

    // The button share_media.js would have pressed (its text), in [webView].
    private fun wouldPress(webView: WebView) =
        app.eval("(function (b) { return b ? (b.innerText || '').trim() : ''; })(window.__astryxShareWouldPress)", webView).trim('"')

    @Test
    fun sharingPhotosToFeed_opensTheComposerWithThemAll() {
        sharePictures("ShareToFeed", SHARED_PHOTOS)
        assertTrue("the composer never opened (share_media.js, FEED_COMPOSER_PAGE_URL)", app.waitFor(45_000) {
            app.url(app.mainWebView()).contains("/composer")
        })
        awaitComposerPhotos(SHARED_PHOTOS)
    }

    // The [count] shared photos in the composer ([message] if it never comes); then the composer as
    // feed_posting.js needs it to keep a post going from its tap on Post (Post itself isn't pressed):
    // at /composer/, with one Post, found as the top row's button right of back (it has no label).
    private fun awaitComposerPhotos(
        count: Int = 1,
        message: String = "the photos never reached the composer (share_media.js: the Photos button or its file input)",
        ms: Long = 45_000,
    ) {
        // Told apart by their pictures: the same photo twice is one.
        val shown = "new Set([].map.call(document.querySelectorAll('img[src^=\"data:image\"]'), function (i) { return i.src; })).size"
        assertTrue({ "$message (${eval(shown)} of $count shown)" }, app.waitFor(ms) { eval("$shown >= $count") == "true" })
        val posts = "[].filter.call(document.querySelectorAll('[role=\"button\"]'), __astryxFeedPosting.isPostButton)" +
            ".map(function (b) { return location.pathname + ' ' + (b.innerText || '').trim(); }).join(' | ')"
        assertEquals(
            "feed_posting.js doesn't find the composer's Post (isPostButton: the top row's button right of back; ${pageShape()})",
            "\"/composer/ Post\"", eval(posts)
        )
    }

    @Test
    fun aPhotoPostedFromTheShareScreen_hasItsTextTyped_andFindsFacebooksPost() {
        shareFromTheShareScreen("ShareToFeed") { it.caption = "Astryxbook live check" }
        awaitComposerPhotos()
        assertTrue({ "share_media.js never found the composer's Post ready (postButton; ${pageShape()})" }, app.waitFor(60_000) {
            wouldPress(app.mainWebView()) == "Post"
        })
        // The page's text boxes, as share_media.js captionBox looks for them: each one's tag, role and text.
        val boxes = "[].map.call(document.querySelectorAll('textarea, [contenteditable=\"true\"], [role=\"textbox\"]'), function (b) {" +
            " return b.tagName + '/' + b.getAttribute('role') + ':' + (b.value !== undefined ? b.value : b.textContent).slice(0, 40); })"
        assertTrue({ "the post's text wasn't typed into the composer's box (share_media.js captionBox; ${eval("$boxes.join(' | ')")})" },
            eval("$boxes.length > 0 && $boxes[0].indexOf('Astryxbook live check') >= 0") == "true")
    }

    @Test
    fun sharingAPhotoToFeed_withTheFeedShowing_opensTheComposerFromHomesBox_andBackStaysInTheApp() {
        openFeed()
        // Back asks "Discard post?" (the draft has the photo); discarded, the composer goes back to Home.
        // The sheet's button: its icon, then "Discard post". A composer the app loaded ([loaded]) may go
        // straight back to Home without asking (2026-11-17, after boxHidden): the draft is gone either way.
        fun discardDraft(loaded: Boolean = false) {
            app.pressBack()
            val discard = "[].filter.call(document.querySelectorAll('[role=\"button\"]'), function (b) {" +
                " return /(^|\\s)Discard post$/.test((b.innerText || '').trim()); }).pop()"
            assertTrue({ "Back from the composer didn't ask to discard the draft (${pageShape()}; ${appState()})" }, app.waitFor(15_000) {
                eval("!!($discard)") == "true" || (loaded && eval("location.pathname") == "\"/\"")
            })
            if (eval("!!($discard)") == "true") eval("($discard).click(); 1")
            assertTrue({ "discarding the draft didn't go back to Home (${pageShape()})" }, app.waitFor(15_000) {
                eval("location.pathname") == "\"/\""
            })
        }
        // Whether the composer came from Home's box, tapped by the app: tapped once more when Facebook
        // reloads Home a moment after the app starts (the share's script runs again on the new page).
        fun shareFromHome(): Boolean {
            val taps = HomeComposer.taps.get()
            val loads = HomeComposer.loads.get()
            sharePictures("ShareToFeed")
            assertTrue({ "the composer never opened (${pageShape()})" }, app.waitFor(30_000) {
                eval("location.pathname") == "\"/composer/\""
            })
            awaitComposerPhotos()
            return HomeComposer.taps.get() > taps && HomeComposer.loads.get() == loads
        }
        // Why the app loaded it (share_media.js's reason, in its log line: noBox, boxHidden, notOpened).
        fun loadReason() = logLines("Astryxbook").lastOrNull { "composer box didn't open" in it }
            ?.substringAfter('(')?.substringBefore(')') ?: "no log line"
        // Shared once more where the app loaded the composer (once in the daily check, 2026-11-11;
        // passed when run again): Home being drawn again as the share came can hide the box.
        if (!shareFromHome()) {
            val reason = loadReason()
            discardDraft(loaded = true)
            assertTrue(
                "the composer was loaded twice, not opened from Home's box (share_media.js composerBox: the widest " +
                    "button in the Photo button's row, tapped by the app; first $reason, then ${loadReason()}; " +
                    "${pageShape()})",
                shareFromHome()
            )
            note("the composer was loaded the first time ($reason), opened from Home's box the second")
        }
        // feed_posting.js wraps Facebook's WebSocket, which carries the photo up: it keeps a post
        // still uploading after Post going (Post itself isn't pressed: the checks never post).
        assertEquals(
            "feed_posting.js saw no photo go up over Facebook's WebSocket " +
                "(${eval("JSON.stringify(window.__astryxFeedPosting && { most: __astryxFeedPosting.mostUnsent, " +
                    "sockets: __astryxFeedPosting.sockets.map(function (s) { return s.url.split('?')[0]; }) })")})",
            "true", eval(
                "!!window.__astryxFeedPosting && __astryxFeedPosting.mostUnsent > 20000 && " +
                    "__astryxFeedPosting.sockets.some(function (s) { return /facebook\\.com\\//.test(s.url); })"
            )
        )
        discardDraft()
        assertFalse("Back from the composer left the app", app.isInBackground())
    }

    @Test
    fun editPhotos_opensTheOwnProfileOnTheDesktopSite_inTheLayer() {
        // edit_post_photos.js's button (on Edit post, whose photos the mobile site can't change) asks
        // for the user's own profile on the desktop site in the Messages layer. The Edit post screen
        // itself needs a post of the test account's own, which it never has (the checks don't post):
        // the button's call is made from Home.
        untestable("Edit post needs a post of the test account's own: Edit photos on its screen wasn't checked")
        open("https://m.facebook.com/")
        eval("window.AstryxPage.postMessage(JSON.stringify({ call: 'layerUrl', url: '$OWN_PROFILE_URL' })); 1")
        assertTrue({ "the profile never opened in the Messages layer (mainViewOpensInLayer; ${appState()})" },
            app.waitFor(30_000) { app.layerOpen() && app.layerWebView()?.let { app.url(it).startsWith("https://www.facebook.com/") } == true })
        val layer = app.layerWebView()!!
        assertTrue({ "the desktop profile showed no page (${layerShape(layer)})" },
            app.waitFor(30_000) { app.eval(shownJs("[role=main]") + ".length > 0", layer) == "true" })
        // Facebook's chat dock reopens the last chat over any desktop page (it covered the profile on
        // the phone, 2026-12-01; the test account's chat too): layer_popups.js hides it off Messages.
        Thread.sleep(5_000)
        assertEquals("a chat window is over the profile (layer_popups.js hideChatDock)", "0",
            app.eval(shownJs("[aria-label=\"Close chat\"]") + ".length", layer))
    }

    // Edit photos end to end, on the test account's kept post (one photo, audience Only me, posted
    // 2026-12-02 for this check, never deleted: EDIT_PHOTOS_POST): its ⋯ > Edit Post on the mobile
    // profile, a real tap on Edit photos (edit_post_photos.js), and the desktop view opening the
    // profile, finding the post by its line and opening Facebook's desktop Edit post on it
    // (find_edited_post.js), with no chat window over it (layer_popups.js). Back then closes it: an
    // Escape it ignores, then its close button. Nothing is changed or saved.
    @Test
    fun editPhotos_opensTheDesktopEditPost_ofThePost() {
        open("https://m.facebook.com/profile.php")
        val post = KEPT_POST_TEXT_JS
        assertTrue({ "the kept test post isn't on the test account's profile (\"$EDIT_PHOTOS_POST\"; ${pageShape()})" },
            app.waitFor(45_000) { eval("!!$post") == "true" })
        // Its ⋯ ("More options for <name>"): the menu button just above the post's text.
        val more = "(function (t) { var top = t.getBoundingClientRect().top; return [].filter.call(" +
            "document.querySelectorAll('[role=button][aria-label^=\"More options\"]'), function (b) {" +
            " var r = b.getBoundingClientRect(); return r.top < top && top - r.top < 200; }).pop(); })($post)"
        assertTrue({ "the post's ⋯ couldn't be tapped (${pageShape()})" }, app.waitFor(15_000) { app.tapOn(app.mainWebView(), more) })
        val editItem = "[].filter.call(document.querySelectorAll('div, span'), function (n) { return n.children.length === 0 &&" +
            " /^Edit post$/i.test((n.textContent || '').trim()); })[0]"
        assertTrue({ "no Edit Post in the post's menu (${pageShape()})" }, app.waitFor(15_000) { app.tapOn(app.mainWebView(), editItem) })
        val button = "document.querySelector('[data-astryx-edit-photos]')"
        assertTrue({ "no Edit photos on the post's Edit post (edit_post_photos.js: a text box and a row of the post's " +
            "thumbnails under a heading; ${pageShape()})" }, app.waitFor(30_000) { eval("!!$button") == "true" })
        assertTrue("Edit photos couldn't be tapped", app.tapOn(app.mainWebView(), button, scroll = false))
        assertTrue({ "Edit photos didn't open the desktop view (${appState()})" }, app.waitFor(30_000) { app.layerOpen() && app.layerWebView() != null })
        val layer = app.layerWebView()!!
        val editor = "[].filter.call(document.querySelectorAll('[role=dialog]'), function (d) {" +
            " var r = d.getBoundingClientRect(); return r.width > 0 && (d.innerText || '').indexOf(${JSONObject.quote(EDIT_PHOTOS_POST)}) >= 0; })[0]"
        assertTrue({ "the post's desktop Edit post never opened (find_edited_post.js: the post by its line, its menu button " +
            "[aria-haspopup=menu], its \"Edit post\"; ${layerShape(layer)})" }, app.waitFor(90_000) {
            app.eval("(function (d) { return !!d && !!d.querySelector('img'); })($editor)", layer) == "true"
        })
        assertEquals("a chat window is over the desktop Edit post (layer_popups.js hideChatDock)", "0",
            app.eval(shownJs("[aria-label=\"Close chat\"]") + ".length", layer))
        // Back: Escape (ignored by the editor), then its close button, after which Facebook asks
        // "Unsaved changes" even with nothing changed: its Discard drops the open editor only.
        app.pressBack()
        Thread.sleep(1500)
        app.pressBack()
        val discard = "[].filter.call(document.querySelectorAll('[role=dialog] [role=button]'), function (b) {" +
            " return b.getBoundingClientRect().width > 0 && (b.innerText || '').trim() === 'Discard'; })[0]"
        // The open dialogs, each with its size and how many dialogs hold it: what Back's corner button is chosen from.
        val dialogs = "[].map.call(document.querySelectorAll('[role=dialog]'), function (d) { var r = d.getBoundingClientRect(), n = 0;" +
            " for (var p = d.parentElement; p; p = p.parentElement) if (p.getAttribute('role') === 'dialog') n++;" +
            " return (d.getAttribute('aria-label') || '-') + ' ' + Math.round(r.width) + 'x' + Math.round(r.height) + ' in ' + n; }).join(', ')"
        assertTrue({ "Back didn't close the desktop Edit post (layer_popups.js __astryxClosePopup; dialogs ${app.eval(dialogs, layer)}; ${layerShape(layer)})" },
            app.waitFor(15_000) {
                if (app.eval("!!$discard", layer) == "true") app.eval("$discard.click(); 1", layer)
                app.eval("!$editor", layer) == "true"
            })
    }

    // The kept post's own page ("Your post", opened by a tap on its text on the profile): its photo
    // and the comment box, in a bar at the screen's foot, once had edit_post_photos.js take it for an
    // Edit post screen and put Edit photos on the post (2026-12-06). The page must show both, and no
    // button. (Its address loaded directly shows the post at the top of Home's feed instead.)
    @Test
    fun aPostsOwnPage_hasNoEditPhotos() {
        open("https://m.facebook.com/profile.php")
        assertTrue({ "the kept test post isn't on the test account's profile (\"$EDIT_PHOTOS_POST\"; ${pageShape()})" },
            app.waitFor(45_000) { app.tapOn(app.mainWebView(), KEPT_POST_TEXT_JS) })
        assertTrue({ "the kept post's own page never showed its text and comment box (${pageShape()})" }, app.waitFor(30_000) {
            eval("location.pathname === '/story.php' && !!document.querySelector('textarea') && !!$KEPT_POST_TEXT_JS") == "true"
        })
        Thread.sleep(3_000)
        assertEquals("Edit photos is on a post's own page (edit_post_photos.js)", "false",
            eval("!!document.querySelector('[data-astryx-edit-photos]')"))
    }

    // empty_badges.js finds a tab's badges by Facebook's keys: the number's count key
    // (data-markup-text-ref-key "….count") and the layers its "….hidden" key shows. Home's tab bar
    // must still have them, and no badge with its number may be hidden by it.
    @Test
    fun theTabBadges_haveTheKeysEmptyBadgesReads_andOnesWithANumberShow() {
        openFeed()
        val paired = "[].filter.call(document.querySelectorAll('[role=tab] [data-markup-text-ref-key$=\".count\"]'), function (c) {" +
            " var key = c.getAttribute('data-markup-text-ref-key').replace(/\\.count$/, '.hidden');" +
            " return !!c.closest('[role=tab]').querySelector('[data-hidden-ref-key=\"' + key + '\"]'); }).length"
        assertTrue({ "no tab badge with a count key and its hidden key (empty_badges.js; ${pageShape()})" },
            app.waitFor(15_000) { eval("$paired > 0") == "true" })
        Thread.sleep(1_000)
        val hiddenWithANumber = "[].filter.call(document.querySelectorAll('[role=tab] [data-markup-text-ref-key]'), function (c) {" +
            " return (c.textContent || '').trim() && c.closest('[data-astryx-empty-badge]'); }).length"
        assertEquals("a tab badge with its number is hidden (empty_badges.js)", "0", eval(hiddenWithANumber))
    }

    // A reply to someone's story (story_reply.js, layer_story_viewer.js): the mobile site answers a
    // tap on a story's "Send message" bar with "Reply to Stories on the app"; the app opens the story
    // in the desktop viewer in the layer, presses its "Click to view story", fits its reply bar
    // to the screen and taps its message box for typing. Nothing is typed or sent. Back closes the layer.
    @Test
    fun aStorysReply_opensItOnTheDesktopSite_withItsReplyBoxOnTheScreen() {
        openFeed()
        val story = "[].filter.call(document.querySelectorAll('[role=button][aria-label]'), function (b) {" +
            " return /'s story/.test(b.getAttribute('aria-label')) && b.getBoundingClientRect().width > 0; })[0]"
        if (eval("!!$story") != "true") {
            untestable("the test account's stories row has no one else's story: a story's reply wasn't checked")
            return
        }
        assertTrue({ "the story couldn't be tapped (${pageShape()})" }, app.tapOn(app.mainWebView(), story, scroll = false))
        assertTrue({ "the story never opened (${pageShape()})" }, app.waitFor(15_000) { eval("location.pathname").startsWith("\"/stories/") })
        val replyBar = "[].filter.call(document.querySelectorAll('div, span'), function (n) { return n.children.length === 0 &&" +
            " /^Send message/.test((n.textContent || '').trim()); })[0]"
        // The test account has no friends: its row shows Pages' stories (National Geographic's, read on
        // the emulator 2026-12-02), which have reactions only, no Send message bar.
        if (!app.waitFor(10_000) { eval("!!$replyBar") == "true" }) {
            untestable("the story in the test account's row takes no replies (a Page's, reactions only): a story's reply wasn't checked")
            return
        }
        assertTrue("the story's Send message bar couldn't be tapped", app.tapOn(app.mainWebView(), replyBar, scroll = false))
        assertTrue({ "the story wasn't opened in the desktop view (story_reply.js: the sheet \"Reply to Stories on the app\"; ${pageShape()})" },
            app.waitFor(30_000) { app.layerOpen() && app.layerWebView() != null })
        val layer = app.layerWebView()!!
        val box = "[].filter.call(document.querySelectorAll('[data-astryx-reply-row] [role=textbox]'), function (b) {" +
            " var r = b.getBoundingClientRect(); return r.width > innerWidth / 2 && r.left >= 0 && r.right <= innerWidth; })[0]"
        assertTrue({ "the desktop story's reply box isn't across the screen (layer_story_viewer.js: Click to view story, the reply bar's two " +
            "lines; ${layerShape(layer)})" }, app.waitFor(60_000) { app.eval("!!$box", layer) == "true" })
        assertTrue({ "the desktop story's message box wasn't tapped for typing (layer_story_viewer.js tapReplyBox; ${layerShape(layer)})" },
            app.waitFor(10_000) { app.eval("document.activeElement && document.activeElement.getAttribute('role') === 'textbox'", layer) == "true" })
        assertTrue({ "the main view stayed on the story under the layer (${pageShape()})" },
            app.waitFor(10_000) { !eval("location.pathname").startsWith("\"/stories/") })
        app.pressBack()
        assertTrue({ "Back didn't close the desktop story (${appState()})" }, app.waitFor(15_000) { !app.layerOpen() })
    }

    @Test
    fun createStoryOnHome_opensTheStoryCreator() {
        open("https://m.facebook.com/")
        // The tray's first story-sized card near the top of Home (isCreateStoryCard in scripts.js).
        val tapCreateStory = {
            eval(
                """
                (function () {
                  var cards = Array.prototype.slice.call(document.querySelectorAll('[role="button"], [data-action-id]'));
                  var card = cards.filter(function (el) {
                    var r = el.getBoundingClientRect();
                    return r.width >= 80 && r.width <= 160 && r.height >= 140 && r.height <= 260;
                  })[0];
                  if (!card || card.getBoundingClientRect().top + window.scrollY > 450) return false;
                  (card.querySelector('[role="button"]') || card).click();
                  return true;
                })()
                """.trimIndent()
            ) == "true"
        }
        // On GitHub the app has twice had no WebView here, after Home had loaded: the tap couldn't
        // run, so the message says what the app had instead.
        if (!app.waitFor(30_000) { tapCreateStory() }) {
            fail("no Create story card on Home (scripts.js isCreateStoryCard) (${pageShape()})")
        }
        // STORIES_ROW_JS tells an English row (where the user's own card, "View your story", can be
        // found after a story is posted) by this label; without it, Home is reloaded blind, fewer times.
        assertEquals("Home's Create story card lost its English label (STORIES_ROW_JS)", "true",
            eval("!!document.querySelector('[aria-label=\"Create story\"]')"))
        val creatorOpen = { app.webViews().drop(1).any { app.url(it).contains("/stories/create") } }
        // A tap before the page listens to taps is lost on a slow emulator: tapped once more.
        val opened = app.waitFor(15_000) { creatorOpen() } || (tapCreateStory() && app.waitFor(20_000) { creatorOpen() })
        if (!opened) fail("Create story never opened the story creator in the Messages layer (${appState()})")
    }

    @Test
    fun removeAds_hidesTheFeedsAds() {
        val counted = AdsHidden.feed
        openFeed()
        // Down the feed until adblock.js has hidden an ad or a label it missed shows up; Facebook
        // loads more posts as the page scrolls.
        var ads = feedAds()
        for (screen in 1..FEED_SCREENS) {
            if (ads.hidden > 0 || ads.missed > 0) break
            scrollDown()
            ads = feedAds()
        }
        if (ads.missed > 0) {
            fail("${ads.missed} Sponsored labels stayed on the feed: adblock.js no longer finds feed ads (by its " +
                "grey span.f5 in div.native-text.rslh, hiding the post's rows: scripts.js hideFeedPost). " +
                "The label: ${ads.missedShape}")
        }
        // The test account's feed has group posts and suggested ones: none found means adblock.js and
        // the hide_* scripts no longer find the feed's posts. Until 2026-10-30 this was only noted,
        // and missed Home splitting each post into rows.
        if (ads.posts == 0) {
            fail("scripts.js feedPostRows found no posts on the feed (rows of [data-type=vscroller] with a " +
                "data-tracking-duration-id) in $FEED_SCREENS screens (${runCatching { eval(FEED_SHAPE_JS) }.getOrDefault("")})")
        }
        if (ads.posts >= 6 && ads.hidden * 2 > ads.posts) {
            fail("adblock.js hid ${ads.hidden} of ${ads.posts} feed posts: the colour it finds ad labels by is on " +
                "normal posts too")
        }
        assertCounted("feed ads", ads.hidden, AdsHidden.feed - counted)
        // The test account is shown no ads (none in any run since 2026-11-02, nor in 170 rows scrolled by
        // hand): checked whenever one comes, else said, not warned of (issue 159 warned of it for weeks
        // with nothing anyone could do). The phone's Ads removed count is the real-world check.
        if (ads.hidden == 0) untestable("no ad on the feed in $FEED_SCREENS screens (${ads.posts} posts): Remove ads wasn't checked there")
    }

    // The ads adblock.js hid reached the app's count (AdsHidden: developer options and the log),
    // which is how a phone, shown ads the test account isn't, tells that Remove ads still finds them.
    private fun assertCounted(what: String, hidden: Int, counted: Int) {
        if (hidden > 0 && counted == 0) {
            fail("adblock.js hid $hidden $what the app never counted (its AstryxPage adHidden call, AdsHidden)")
        }
    }

    @Test
    fun removeAds_emptiesTheReelsAds() {
        val counted = AdsHidden.reels
        openPlayingReel()
        // Through the reels, one at a time, until adblock.js has emptied an ad or a label it missed
        // shows up; Facebook adds reels as the user moves on.
        var ads = reelAds()
        var stuck = 0
        for (reel in 1..REELS_TO_SEE) {
            if (ads.hidden > 0 || ads.missed > 0 || stuck >= 3) break
            val moved = eval(NEXT_REEL_JS) == "true"
            Thread.sleep(2500)
            stuck = if (moved) 0 else stuck + 1
            ads = reelAds()
        }
        if (ads.missed > 0) {
            fail("${ads.missed} of ${ads.posts} reels kept an ad label: adblock.js no longer finds it (a span " +
                "holding just the label in div.vertically-snappable). The label: ${ads.missedShape}")
        }
        if (ads.posts >= 6 && ads.hidden * 2 > ads.posts) {
            fail("adblock.js emptied ${ads.hidden} of ${ads.posts} reels as ads")
        }
        assertCounted("reel ads", ads.hidden, AdsHidden.reels - counted)
        // As on the feed: the test account gets no reel ads.
        if (ads.hidden == 0) untestable("no ad in ${ads.posts} reels: Remove ads wasn't checked on reels")
    }

    @Test
    fun aReelsPlayer_hasItsMp4InDataVideoUrl() {
        // Downloads (download_content.js) and the lock-screen audio hand-off (PIP_HANDOFF_ARM_JS)
        // take a video's file from its player's data-video-url: the <video> itself plays a blob:.
        openPlayingReel()
        val started = eval(VIDEO_FILE_JS).trim('"')
        if (started != "fetching") {
            fail("the playing reel's player has no MP4 in data-video-url (download_content.js, " +
                "PIP_HANDOFF_ARM_JS): $started (${pageShape()})")
        }
        var file = "pending"
        assertTrue("data-video-url's file never answered", app.waitFor(30_000) {
            file = eval("window.__canaryVideoFile").trim('"')
            file != "pending"
        })
        assertTrue(
            "data-video-url isn't an MP4 the page can fetch, as a download does: $file",
            file.startsWith("status=200 ") && (" type=video/" in file || " box=ftyp" in file)
        )
    }

    // What the feed showed and hid so far (FEED_EXTRAS_JS): the story tray's Create story still on
    // screen, and the suggested posts, People you may know and reels boxes seen, shown or hidden.
    private data class FeedExtras(
        val storyTrayShown: Boolean, val suggested: Seen, val pymk: Seen, val reels: Seen, val shape: String,
    ) {
        data class Seen(val shown: Int, val hidden: Int)

        companion object {
            fun parse(raw: String): FeedExtras {
                val parts = raw.trim('"').split('|')
                fun seen(i: Int) = parts.getOrElse(i) { "" }.split(',').map { it.toIntOrNull() ?: 0 }
                    .let { Seen(it.getOrElse(0) { 0 }, it.getOrElse(1) { 0 }) }
                return FeedExtras(parts.getOrElse(0) { "" } == "1", seen(1), seen(2), seen(3), parts.getOrElse(4) { "" })
            }
        }
    }

    // What adblock.js did on the feed so far (FEED_ADS_JS).
    private fun feedAds() = AdCount.parse(eval(FEED_ADS_JS))

    // What adblock.js did on the reels so far (REEL_ADS_JS).
    private fun reelAds() = AdCount.parse(eval(REEL_ADS_JS))

    // Posts (or reels) seen, the ads adblock.js hid among them, the ones still showing an ad label
    // and the last such label's shape (tag, class, colour: no text).
    private data class AdCount(val posts: Int, val hidden: Int, val missed: Int, val missedShape: String) {
        companion object {
            fun parse(json: String): AdCount {
                val parts = json.trim('"').split('|')
                if (parts.size < 4) return AdCount(0, 0, 0, "")
                return AdCount(
                    parts[0].toIntOrNull() ?: 0, parts[1].toIntOrNull() ?: 0, parts[2].toIntOrNull() ?: 0, parts[3]
                )
            }
        }
    }

    @Test
    fun theFeed_keepsTheDeviceInfoKeyTheRelayoutClears() {
        // After an empty PiP window, RELAYOUT_PAGE_JS removes this key so that m.facebook.com sends
        // the screen's size again and lays pages out for the full window, not the PiP one's.
        open("https://m.facebook.com/")
        val found = app.waitFor(30_000) {
            eval("sessionStorage.getItem('$DEVICE_INFO_KEY') !== null") == "true"
        }
        if (!found) {
            val keys = eval(
                "Object.keys(sessionStorage).filter(function (k) { return k.indexOf('sharedprefs') === 0; }).join(',')"
            ).trim('"')
            fail("m.facebook.com no longer notes in sessionStorage when it sent the device's details " +
                "($DEVICE_INFO_KEY): RELAYOUT_PAGE_JS can't make it lay pages out for the full window " +
                "after an empty PiP window. Its keys now: ${keys.ifEmpty { "none" }}")
        }
    }

    // The chat the Messages layer checks open (-e fbChat): one of the test account's chats with a
    // photo and a shared reel in it, given as its address, what follows /messages/ in it
    // ("e2ee/t/<id>" for an end-to-end encrypted chat) or a bare id. Returns that path ("t/<id>",
    // "e2ee/t/<id>"); without it the check is skipped. Only a device that holds the chat's keys
    // shows an end-to-end encrypted chat's messages: GitHub's emulator, logged in by cookies, gets
    // the chat's restore prompt instead (2026-10-24), so these checks run on the local emulator.
    private fun testChat(): String {
        val chat = InstrumentationRegistry.getArguments().getString("fbChat")?.trim()?.takeIf { it.isNotEmpty() }
        assumeTrue("the Messages layer checks need a test chat (-e fbChat)", chat != null)
        return chatPath(chat!!)
    }

    // Messages in desktop mode on, and the chat opened from the main view as a tap on a Messages
    // link would: in the Messages layer (messagesDesktopUrl keeps an e2ee/t/<id> path). An
    // end-to-end encrypted chat opened at its address shows the chat list first at phone width
    // (Facebook's): its row is tapped, as the user would. Returns the layer.
    private fun openChatInTheLayer(chat: String): WebView {
        runBlocking { SettingsDataStore(app.context).setMessagesDesktop(true) }
        open("https://m.facebook.com/messages/$chat/")
        assertTrue({ "a Messages link never opened the Messages layer (${appState()})" }, app.waitFor(30_000) {
            app.layerWebView()?.let { app.url(it).contains("/messages/") } == true
        })
        val layer = app.layerWebView()!!
        assertTrue({ "the test chat (FB_TEST_CHAT) never showed in the Messages layer (${layerShape(layer)})" },
            app.waitFor(45_000) { app.eval(chatShownJs(chat), layer) == "true" })
        return layer
    }

    private fun layerShape(layer: WebView) = runCatching { app.eval(LAYER_SHAPE_JS, layer) }.getOrElse { "no layer page (${appState()})" }

    @Test
    fun aPhotoInAChat_fillsTheLayersViewer_andBackClosesIt() {
        val chat = testChat()
        val layer = openChatInTheLayer(chat)
        if (!app.waitFor(45_000) { app.eval(OPEN_CHAT_PHOTO_JS, layer) == "true" }) {
            fail("no photo to open in the test chat (FB_TEST_CHAT) (${layerShape(layer)})")
        }
        assertTrue(
            "the chat's photo viewer was never laid out for the phone (layer_photo_viewer.js: the photo " +
                "between two arrow columns) (${app.eval(PHOTO_VIEWER_SHAPE_JS, layer)})",
            app.waitFor(20_000) { app.eval(PHOTO_VIEWER_OPEN_JS, layer) == "true" }
        )

        app.pressBack()
        assertTrue("Back didn't close the photo (window.__astryxClosePhotoViewer)", app.waitFor(10_000) {
            app.eval(PHOTO_VIEWER_OPEN_JS, layer) == "false"
        })
        Thread.sleep(1500)
        assertTrue("Back closed the Messages layer too", app.layerOpen())
        assertTrue("Back left the chat (${layerShape(layer)})", app.eval("location.pathname", layer).contains("/t/"))
    }

    // The message box's emoji picker, opened by a real tap, stays open and on the screen (layer_popups.js:
    // the search box it focuses let go, as the keyboard closed it; placed below the screen, moved onto
    // it), and Back closes it first, the chat staying. A reaction's "+" opens the same kind of picker
    // (the user's report): not checked here, as its bar needs a message hovered. Nothing is sent.
    @Test
    fun aChatsEmojiPicker_staysOpenOnTheScreen_andBackClosesIt() {
        val layer = openChatInTheLayer(testChat())
        if (!app.waitFor(30_000) { app.tapOn(layer, CHAT_EMOJI_BUTTON_JS) }) {
            fail("no emoji button in the test chat's message box (aria-label \"Choose an emoji\") (${layerShape(layer)})")
        }
        assertTrue({ "the emoji picker never showed (${app.eval(EMOJI_PICKER_JS, layer)})" },
            app.waitFor(10_000) { app.eval(EMOJI_PICKER_JS, layer) == "\"shown\"" })
        Thread.sleep(2000)
        assertEquals("the emoji picker closed by itself or left the screen (layer_popups.js: its search box let go, its place fitted)",
            "\"shown\"", app.eval(EMOJI_PICKER_JS, layer))

        app.pressBack()
        assertTrue("Back didn't close the emoji picker (layer_popups.js __astryxClosePopup)",
            app.waitFor(10_000) { app.eval(EMOJI_PICKER_JS, layer) == "\"none\"" })
        Thread.sleep(1500)
        assertTrue("Back closed the Messages layer too", app.layerOpen())
        assertTrue({ "Back left the chat for the chat list (${layerShape(layer)})" }, app.eval("!!$MESSAGE_BOX_FIND_JS", layer) == "true")
    }

    @Test
    fun aReelSharedInAChat_opensInTheMainView_andBackGoesBackToTheChat() {
        val chat = testChat()
        val layer = openChatInTheLayer(chat)
        if (!app.waitFor(45_000) { app.tapOn(layer, CHAT_REEL_JS) }) {
            fail("no shared reel (a link to /reel/ or /share/r/) in the test chat (FB_TEST_CHAT) (${layerShape(layer)})")
        }
        assertTrue({ "the reel didn't leave the Messages layer (messagesLayerExit) (${layerShape(layer)})" }, app.waitFor(20_000) {
            !app.layerOpen() && app.url(app.mainWebView()).let { it.startsWith("https://m.facebook.com/reel/") }
        })

        app.pressBack()
        assertTrue("Back on the reel never showed the chat again (MessagesLayerState)", app.waitFor(15_000) { app.layerOpen() })
        assertTrue({ "the layer came back somewhere other than the chat (${layerShape(layer)})" }, app.waitFor(15_000) {
            app.eval("location.pathname", layer).contains("/t/")
        })
        // Under the chat, the main view goes back to where it was: each reel opened from a chat
        // stayed there otherwise, and once Messages closed, every Back showed one of them again.
        assertTrue("the main view stayed on the reel under the chat (MessagesLayerState.mainBeforeReel)",
            app.waitFor(10_000) { !app.url(app.mainWebView()).startsWith("https://m.facebook.com/reel/") })
    }

    @Test
    fun aPostSharedInAChat_opensInTheMainView_andBackShowsTheChatAtIt() {
        val chat = testChat()
        val layer = openChatInTheLayer(chat)
        if (!app.waitFor(45_000) { app.tapOn(layer, CHAT_POST_JS) }) {
            fail("no shared post (a link to /share/p/) in the test chat (${layerShape(layer)})")
        }
        // Like a reel: the post in the main view (m.facebook.com shows it as Home, the post at the
        // top), the chat kept out of sight behind it.
        assertTrue({ "the shared post didn't leave the Messages layer (messagesLayerExit) (${layerShape(layer)})" },
            app.waitFor(30_000) { !app.layerOpen() })
        // Shown as Home, with the post as a "From your link" card further down: scrolled to it.
        assertTrue("the post opened from the chat isn't at the top of the main view (linked_post.js)",
            app.waitFor(15_000) { eval(LINKED_POST_AT_TOP_JS) == "true" })

        app.pressBack()
        assertTrue("Back on the post never showed the chat again (MessagesLayerState)", app.waitFor(15_000) { app.layerOpen() })
        assertTrue({ "Back from the shared post didn't show the chat (${layerShape(layer)})" }, app.waitFor(20_000) {
            app.eval(CHAT_OPEN_JS, layer) == "true"
        })
        // The same chat, where it was: not reloaded at its latest messages.
        assertTrue("the chat came back without the shared post on screen",
            app.waitFor(10_000) { app.eval(CHAT_POST_ON_SCREEN_JS, layer) == "true" })
    }

    @Test
    fun aPostThenAReelFromAChat_backEndsOnTheFeed_withNothingLeftBehind() {
        // The phone's sequence (2026-10-25): each Back after Messages closed played the reel again.
        val chat = testChat()
        val layer = openChatInTheLayer(chat)
        val main = app.mainWebView()
        val start = mainHistory().current
        val backToTheChat = { what: String ->
            app.pressBack()
            assertTrue("Back on the $what never showed the chat again", app.waitFor(15_000) {
                app.layerOpen() && app.eval(CHAT_OPEN_JS, layer) == "true"
            })
        }

        if (!app.waitFor(45_000) { app.tapOn(layer, CHAT_POST_JS) }) fail("no shared post in the test chat (${layerShape(layer)})")
        assertTrue("the shared post didn't leave the Messages layer", app.waitFor(30_000) { !app.layerOpen() })
        backToTheChat("post")
        if (!app.waitFor(45_000) { app.tapOn(layer, CHAT_REEL_JS) }) fail("no shared reel in the test chat (${layerShape(layer)})")
        assertTrue("the reel didn't leave the Messages layer", app.waitFor(30_000) {
            !app.layerOpen() && app.url(main).startsWith("https://m.facebook.com/reel/")
        })
        backToTheChat("reel")
        assertTrue("the main view didn't go back to where it was before the post and the reel", app.waitFor(10_000) {
            mainHistory().current <= start
        })

        app.pressBack()
        assertTrue("Back in the chat didn't show the chat list", app.waitFor(10_000) {
            app.layerOpen() && app.eval(chatListShownJs(chat), layer) == "true"
        })
        app.pressBack()
        assertTrue("Back on the chat list didn't close Messages", app.waitFor(10_000) { !app.layerOpen() })
        Thread.sleep(2000)
        // Nothing the chat opened is left in the main view, on screen or behind it.
        val pages = mainHistory().let { it.urls.take(it.current + 1) }
        val left = pages.filter { "/reel/" in it || "/share/p/" in it || "/posts/" in it }
        assertTrue("the main view kept what the chat opened: ${left.map { it.replace(Regex("\\d{6,}"), "N").substringBefore('?') }}",
            left.isEmpty())
    }

    @Test
    fun aReelThatComesBackAsAStory_opensItsReelPage() {
        // Some reels' share links (a reel posted as a video in a post) come back as the story's
        // address, which shows the reel as a post on Home (seen on a Galaxy A56, 2026-10-25; the
        // test account's links go to /reel/<id> directly). Followed inside Messages, such a story
        // opens the reel's own page in the main view (MessagesDesktop reelOf); this checks
        // Facebook still shows the reel at /reel/<story_fbid>.
        followedInMessages_opensTheReelPage(STORY_OF_A_REEL, STORY_REEL_ID, "a reel's story")
    }

    @Test
    fun aVideoFollowedInMessages_opensItsReelPage() {
        // A video shared in a chat opened the desktop Watch page in the layer, laid out phone-wide
        // with its video half off the screen (a Galaxy A56, 2026-11-26). Its Watch address now opens
        // the mobile reel player (MessagesDesktop reelOf); this checks Facebook still shows a video,
        // a wide one (NASA's) included, at /reel/<id>.
        followedInMessages_opensTheReelPage("https://www.facebook.com/watch/?v=$WIDE_VIDEO_ID", WIDE_VIDEO_ID, "a video's Watch page")
    }

    /** [url], followed inside Messages (its inbox: no chat needed), opens reel [reelId]'s page in the main view. */
    private fun followedInMessages_opensTheReelPage(url: String, reelId: String, what: String) {
        runBlocking { SettingsDataStore(app.context).setMessagesDesktop(true) }
        open("https://m.facebook.com/messages/")
        assertTrue({ "Messages never opened in the layer (${appState()})" }, app.waitFor(30_000) {
            app.layerWebView()?.let { app.url(it).contains("/messages") } == true
        })
        val layer = app.layerWebView()!!
        // Once the inbox has loaded: a move made while it still loads was lost to the page's own.
        assertTrue({ "the Messages inbox never finished loading (${layerShape(layer)})" }, app.waitFor(30_000) {
            app.onActivity { layer.progress } == 100 && app.eval("!!window.__astryxLayerNavInstalled", layer) == "true"
        })
        Thread.sleep(2000)
        app.eval("location.href = '$url'; 1", layer)
        assertTrue({ "$what didn't open the reel's page in the main view (MessagesDesktop reelOf) (${appState()})" },
            app.waitFor(30_000) { app.url(app.mainWebView()).startsWith("https://m.facebook.com/reel/$reelId") })
        // Once (2026-11-10's daily run) the reel's address showed Home instead: the main view's
        // history says whether Facebook redirected it or the page moved there itself.
        assertTrue({ "Facebook no longer shows $what's reel at /reel/<id> (${pageShape()}; main view: ${mainHistory()})" }, app.waitFor(30_000) {
            eval("document.querySelectorAll('video').length > 0") == "true"
        })
    }

    @Test
    fun backToAReelLoadedAgain_thenBack_endsOnThePageBeforeIt() {
        // Facebook answers some accounts' full loads of a reel with a redirect to its app
        // (intent://…, the app opens the web fallback): Back to such a reel then landed on a new
        // copy of it on top, and every further Back added another (BackHistory; a Galaxy A56,
        // 2026-10-30; the test account's reel loaded normally then). Home, the public reel and
        // Notifications, each opened by the app as a link is; Back twice must end on Home.
        openFeed()
        val main = app.mainWebView()
        loadInMain(PUBLIC_REEL_URL)
        awaitPage("the public reel never showed its video", "!!document.querySelector('video')")
        if (loadedFromIntentFallback()) note("Facebook sent the public reel's page to its app (intent://): the app opened its web fallback")
        loadInMain("https://m.facebook.com/notifications/")
        awaitPage("Notifications never loaded", "location.pathname.indexOf('/notifications') === 0 && $FEED_SHOWN_JS")

        app.pressBack()
        assertTrue({ "Back on Notifications didn't go back to the reel (history: ${mainHistory()}; the app's Back: " +
            "${logLines("Astryxbook").lastOrNull { it.startsWith("Back: ") }}; dialogs: " +
            "${eval("document.querySelectorAll('[role=dialog]').length")})" }, app.waitFor(30_000) {
            app.url(main).startsWith(PUBLIC_REEL_URL) && app.onActivity { main.progress } == 100
        })
        val bouncedOnBack = loadedFromIntentFallback()
        if (bouncedOnBack) note("Facebook sent the reel's page to its app when Back loaded it again (intent://)")
        Thread.sleep(2000)
        app.pressBack()
        assertTrue({ "Back on the reel didn't go back to Home (main view at ${app.url(main).substringBefore('?')}; " +
            "the reel's load bounced through intent://: $bouncedOnBack)" }, app.waitFor(30_000) {
            eval("location.pathname") == "\"/\""
        })
    }

    @Test
    fun backInAChat_goesToTheChatList_andThenClosesTheLayer() {
        val chat = testChat()
        val layer = openChatInTheLayer(chat)
        app.pressBack()
        assertTrue(
            "Back in the chat didn't go to the chat list (messages_layer_nav.js chatBackButton: the header's Back " +
                "button, right beside the chat's name) (${layerShape(layer)})",
            app.waitFor(10_000) { !app.layerOpen() || app.eval(chatListShownJs(chat), layer) == "true" }
        )
        assertTrue("Back in the chat closed the Messages layer (no Back button found in the chat's header)", app.layerOpen())
        app.pressBack()
        assertTrue("Back on the chat list didn't close the Messages layer", app.waitFor(10_000) { !app.layerOpen() })
    }

    // The group's composer opened from its own box ("Write something...", tapped by the app) and its
    // Photos button given them all at once, each drawn: given one by one through the group's Photo
    // button, the earlier ones were drawn empty (data:, 2026-12-08).
    @Test
    fun sharingPhotosToAGroup_opensItsComposerWithThemAll() {
        val taps = HomeComposer.taps.get()
        sharePictures("ShareToGroup", SHARED_PHOTOS)
        assertTrue({ "the share never opened the groups (GROUPS_PAGE_URL) (${appState()})" }, app.waitFor(45_000) {
            app.url(app.mainWebView()).contains("/groups")
        })
        Thread.sleep(3000)
        // The user picks the group: the public test group the test account joined.
        eval("location.href = '$TEST_GROUP_URL'; 1")
        awaitComposerPhotos(
            SHARED_PHOTOS,
            "the photos never reached the group's composer, or not all drawn (share_media.js composerFromBox: the " +
                "group's box, the widest button in its Photo button's row, then the composer's Photos) (${pageShape()})",
            60_000,
        )
        assertTrue("the group's composer wasn't opened from its box (share_media.js composerBox)", HomeComposer.taps.get() > taps)
    }

    // [count] plain pictures shared to Your story: the story creator in the Messages layer.
    private fun shareToStory(count: Int = 1): WebView {
        sharePictures("ShareToStory", count, 720, 1280)
        assertTrue({ "the share never opened the story creator in the Messages layer (${appState()})" }, app.waitFor(45_000) {
            app.layerWebView()?.let { app.url(it).contains("/stories/create") } == true
        })
        return app.layerWebView()!!
    }

    private fun assertStoryEditorLaidOut(layer: WebView) {
        assertTrue("story_layout.js never laid out the story editor", app.waitFor(60_000) {
            app.eval(STORY_LAYOUT_JS, layer).trim('"').startsWith("ok ")
        })
    }

    @Test
    fun sharingAPhotoToYourStory_laysOutTheStoryEditor() {
        val skippedBefore = StoryBackgrounds.skipped.get()
        val layer = shareToStory()
        var shape = ""
        val laidOut = app.waitFor(60_000) {
            shape = app.eval(STORY_LAYOUT_JS, layer).trim('"')
            shape.startsWith("ok ")
        }
        if (!laidOut) {
            fail("story_layout.js never laid out the story editor with the shared photo (found by role: the " +
                "preview, the tools sidebar, Discard / Share): $shape")
        }
        // The creator's page preloads its text-story backgrounds (16 MB, 2026-11-03), which a story share
        // answers empty (StoryBackgrounds); none seen means Facebook moved them, and shares are slow again
        // on a weak link, or the page no longer preloads them.
        assertTrue("the story creator requested no text-story backgrounds (scontent…/v/t39.10873-6/, " +
            "isStoryBackgroundUrl) for StoryBackgrounds to skip", StoryBackgrounds.skipped.get() > skippedBefore)
    }

    @Test
    fun twoPhotosSharedToYourStory_theFirstDiscarded_theSecondComesInTheEditor() {
        // The creator takes one file at a time (share_media.js shareToStory): back to choosing a
        // story after Discard (or Share, never pressed here), it gets the next. Nothing is posted.
        val layer = shareToStory(2)
        assertStoryEditorLaidOut(layer)
        assertEquals("the story creator didn't take the first photo alone", 1, ShareMediaQueue.remaining(ShareTarget.STORY))
        app.eval("document.querySelector('[data-astryx-story=actions] [role=button]').click(); 1", layer)
        // Facebook asks "Discard story?": its own Discard, the dialog's button by its English label.
        val confirm = "[].filter.call(document.querySelectorAll('[role=dialog] [role=button]'), function (b) {" +
            " return (b.innerText || '').trim() === 'Discard'; })[0]"
        assertTrue({ "Discard on the story editor didn't ask \"Discard story?\" (${app.eval("${shownJs("[role=dialog]")}.length", layer)} " +
            "dialogs)" }, app.waitFor(15_000) { app.eval("!!($confirm)", layer) == "true" })
        app.eval("($confirm).click(); 1", layer)
        assertTrue("the second photo never went to the story creator after the first was discarded (share_media.js " +
            "readyStoryInput: the chooser's fresh file input)", app.waitFor(30_000) { !ShareMediaQueue.pending(ShareTarget.STORY) })
        assertStoryEditorLaidOut(layer)
    }

    @Test
    fun aStoryFromTheShareScreen_withItsText_findsFacebooksShareToStory() {
        shareFromTheShareScreen("ShareToStory", 720, 1280) {
            it.texts[0] = listOf(StoryTextLayer("Live check"))
            it.altTexts[0] = "Astryxbook live check"
            it.aiLabel = true
        }
        assertTrue({ "share_media.js never found Share to story ready (storyShareButton: the last of story_layout.js's bottom " +
            "row, the story in its editor, no dialog; ${app.layerWebView()?.let { app.eval(STORY_LAYOUT_JS, it) }})" }, app.waitFor(90_000) {
            app.layerWebView()?.let { wouldPress(it) } == "Share to story"
        })
        // The share screen's alternative text and AI label went into Facebook's editor first
        // (share_media.js storyExtras): its switch on, and the text kept as a custom one, as the
        // Alternative text panel shows it again (closed by its Done after).
        val layer = app.layerWebView()!!
        assertEquals("the share screen's AI label and alt text weren't put into Facebook's editor (storyExtras: the " +
            "switch input[role=switch], the Alternative text tool and its CUSTOM radio)",
            "\"AI label: true, alt text: true\"",
            app.eval("(function (e) { return e ? 'AI label: ' + e.aiLabel + ', alt text: ' + e.altText : 'none'; })(window.__astryxStoryExtras)", layer))
        assertEquals("the AI label switch isn't on in Facebook's editor", "true",
            app.eval("(document.querySelector('input[type=checkbox][role=switch]') || {}).checked === true", layer))
        app.eval("(function (t) { var tools = document.querySelectorAll('[data-astryx-story=tool]');" +
            " for (var i = 0; i < tools.length; i++) if (/alternative text/i.test(tools[i].innerText)) { tools[i].click(); return; } })(); 1", layer)
        assertTrue({ "Facebook's Alternative text panel didn't keep the custom text (${app.eval(
            "JSON.stringify([].map.call(document.querySelectorAll('textarea'), function (b) { return b.value; }))", layer)})" },
            app.waitFor(15_000) {
                app.eval("(function (c) { var t = document.querySelector('textarea'); return !!c && c.checked && !!t &&" +
                    " t.value === 'Astryxbook live check'; })(document.querySelector('input[type=radio][name=CUSTOM]'))", layer) == "true"
            })
    }

    // The share screen's music picker against Facebook's real story creator (nothing posted): the
    // photo goes to the creator, Facebook's For you songs are read from its own answer (story_music.js),
    // a search finds songs, one is chosen, its clip start is moved by real drags and taken by
    // Facebook (its preview played from there), Done keeps it (Facebook's Add music greyed out) with
    // its sticker hidden on the story (story_layout.js: so it's off the posted story too), and Share
    // finds Share to story (never pressed).
    @Test
    fun aStorysMusic_fromTheShareScreen_worksFacebooksMusicPanel() {
        shareFromTheShareScreen("ShareToStory", 720, 1280, prepare = { shared ->
            app.onActivity { it.nativeShare.onMusic(0) }
            assertTrue({ "Facebook's music panel never opened for the photo (story_music.js open: the Add music tool, " +
                "usable once the editor shows the story; ${app.layerWebView()?.let { app.eval(STORY_MUSIC_STATE_JS, it) }})" },
                app.waitFor(90_000) { shared.musicReady == true })
            assertTrue({ "no For you songs read from Facebook's answer (story_music.js: StoriesCreateMusicSelectorMainPageQuery's " +
                "AudioAssets; ${StoryMusic.songs("")?.size} songs)" }, app.waitFor(30_000) { (StoryMusic.songs("")?.size ?: 0) >= 5 })
            val forYou = StoryMusic.songs("")!!
            assertTrue("For you songs without a title, an artist, a cover or a length: ${forYou.take(3)}",
                forYou.all { it.title.isNotBlank() && it.artist.isNotBlank() && it.cover.startsWith("https://") && it.durationMs > 0 })
            app.onActivity { it.nativeShare.onSearch("love") }
            assertTrue({ "a search found no songs (story_music.js search: typed into Facebook's box, Enter; " +
                "${app.layerWebView()?.let { app.eval(STORY_MUSIC_STATE_JS, it) }})" },
                app.waitFor(30_000) { (StoryMusic.songs("love")?.size ?: 0) > 0 })
            val song = StoryMusic.songs("love")!!.first()
            // Its preview plays, as the picker shows it (story_music.js playback: its row's button
            // Pause, the Audio Facebook plays it in).
            app.onActivity { it.nativeShare.onPlay(song) }
            assertTrue({ "the song's preview isn't read as playing (story_music.js playback; ${runBlocking { StoryMusic.playback() }})" },
                app.waitFor(15_000) { runBlocking { StoryMusic.playback() }?.let { it.songId == song.id && !it.paused && it.ms >= 0 } == true })
            app.onActivity { it.nativeShare.onChoose(song) }
            assertTrue({ "the song wasn't chosen in Facebook's panel (story_music.js choose: its row by title and artist; ${song.title})" },
                app.waitFor(30_000) { shared.music?.song == song })
            // Its clip plays, as the picker shows it (story_music.js playback: the page's <audio>), and
            // the picker's Pause pauses it (toggle: the clip bar's Pause).
            assertTrue({ "the chosen song's clip isn't read as playing (story_music.js playback; ${runBlocking { StoryMusic.playback() }})" },
                app.waitFor(15_000) { runBlocking { StoryMusic.playback() }?.let { !it.paused && it.ms >= 0 } == true })
            runBlocking { StoryMusic.toggle() }
            assertTrue({ "the picker's Pause didn't pause the clip (story_music.js toggle: the clip bar's Pause; " +
                "${runBlocking { StoryMusic.playback() }})" }, app.waitFor(10_000) { runBlocking { StoryMusic.playback() }?.paused == true })
            app.onActivity { it.nativeShare.onStart(song.durationMs / 2) }
            assertTrue({ "Facebook didn't take the clip's start (StoryMusic.setStart: finger drags on its strip, then its " +
                "preview played again; ${shared.music})" }, app.waitFor(60_000) { (shared.music?.startMs ?: 0) > 0 })
            app.onActivity { it.nativeShare.onMusicClosed() }
            assertSongKept()
        }) { }
        assertShareToStoryFound()
    }

    // A story of two photos, the first with a song (♪: a search's first, its start moved): on Share
    // (nothing pressed), Facebook's editor loaded anew for the first story asks for its song
    // (share_media.js storySong) and the app puts it in there (StoryMusic.apply: the song found by its
    // title, chosen, its start, Done), then Share to story is found. Each photo of several is its own
    // story, so each one's song goes in as its turn comes; the second one's turn needs the first posted.
    @Test
    fun aStoryOfSeveralPhotos_getsAPhotosSong_inItsOwnStory() {
        var applied = 0
        var chosen: MusicChoice? = null
        shareFromTheShareScreen("ShareToStory", 720, 1280, count = 2, prepare = { shared ->
            app.onActivity { it.nativeShare.onMusic(0) }
            assertTrue({ "Facebook's music panel never opened for the first photo (${app.layerWebView()?.let { app.eval(STORY_MUSIC_STATE_JS, it) }})" },
                app.waitFor(90_000) { shared.musicReady == true })
            app.onActivity { it.nativeShare.onSearch("love") }
            assertTrue("a search found no songs", app.waitFor(30_000) { (StoryMusic.songs("love")?.size ?: 0) > 0 })
            val song = StoryMusic.songs("love")!!.first()
            app.onActivity { it.nativeShare.onChoose(song) }
            assertTrue("the song wasn't chosen in Facebook's panel", app.waitFor(30_000) { shared.music?.song == song && shared.music?.startMs != null })
            app.onActivity { it.nativeShare.onStart(song.durationMs / 3) }
            assertTrue({ "Facebook didn't take the clip's start (${shared.music})" }, app.waitFor(60_000) { (shared.music?.startMs ?: 0) > 0 })
            app.onActivity { it.nativeShare.onMusicClosed() }
            assertTrue("the song isn't the first photo's alone (${shared.musics.toList()})", shared.musics[0]?.song == song && shared.musics[1] == null)
            applied = StoryMusic.applied
            chosen = shared.musics[0]
        }) { }
        assertTrue({ "the first story's song was never put into its editor (share_media.js storySong, StoryMusic.apply; " +
            "${app.layerWebView()?.let { app.eval(STORY_MUSIC_STATE_JS, it) }})" }, app.waitFor(120_000) { StoryMusic.applied > applied })
        // At the start chosen (in a fresh editor the first drag on its clip strip was once ignored, and
        // the song went in at 0:00).
        val put = StoryMusic.lastApplied
        assertTrue("the song went in at ${put?.startMs} ms, not the ${chosen?.startMs} ms chosen (StoryMusic.setStart)",
            put?.song == chosen?.song && abs((put?.startMs ?: -1) - (chosen?.startMs ?: 0)) <= 2_000)
        assertSongKept()
        assertShareToStoryFound()
    }

    // The song chosen kept in Facebook's editor (its Add music greyed out after Done), its sticker
    // hidden on the story (story_layout.js: so it's off the posted story too), as for a song added there.
    private fun assertSongKept() {
        val layer = app.layerWebView()!!
        assertTrue({ "the song wasn't kept (Facebook's Add music still usable after Done; ${app.eval(STORY_MUSIC_STATE_JS, layer)})" },
            app.waitFor(15_000) {
                app.eval("[].some.call(document.querySelectorAll('[data-astryx-story=tool]'), function (t) {" +
                    " return /music/i.test(t.innerText) && t.getAttribute('tabindex') === '-1'; })", layer) == "true"
            })
        assertTrue({ "the song's sticker is on the story (story_layout.js musicSticker: a button over the photo with " +
            "its title and art; ${app.eval(shownJs("[data-astryx-story=main] [role=button]") + ".length", layer)} buttons on it)" },
            app.waitFor(15_000) {
                app.eval("(function (s) { return !!s && getComputedStyle(s).visibility === 'hidden'; })" +
                    "(document.querySelector('[data-astryx-story-music-hidden]'))", layer) == "true"
            })
    }

    // share_media.js found Facebook's Share to story ready (and, the check's way, pressed nothing).
    private fun assertShareToStoryFound() {
        assertTrue({ "share_media.js never found Share to story ready after the music (pressStory; " +
            "${app.layerWebView()?.let { app.eval(STORY_LAYOUT_JS, it) + " share run " + app.eval("window.__astryxShareRunning", it) +
                " dialogs " + app.eval("JSON.stringify(${shownJs("[role=dialog]")}.map(function (d) {" +
                    " return d.getAttribute('aria-label') || (d.innerText || '').replace(/\\s+/g, ' ').slice(0, 80); }))", it) }})" },
            app.waitFor(90_000) { app.layerWebView()?.let { wouldPress(it) } == "Share to story" })
    }

    @Test
    fun theStoryEditorsMusicList_isClosedByATapOnDiscard() {
        // Facebook's popups aren't modal (Share posted a story with the music list open, Galaxy A56,
        // 2026-10-27): story_layout.js dims Discard and Share while one is open and a tap on either
        // only closes it, through its close button. Tried with Discard, never Share: had the tap
        // gone through, it would only ask "Discard story?".
        // A real tap: the list's search box took the focus from it, and the keyboard came up over
        // the list (2026-11-16); story_layout.js takes the focus off it.
        val layer = shareToStory()
        assertStoryEditorLaidOut(layer)
        val music = "[].filter.call(document.querySelectorAll('[data-astryx-story=tool]'), function (b) {" +
            " return /music/i.test(b.innerText); })[0]"
        assertTrue("no Add music tool on the story editor (by its English label, among story_layout.js's " +
            "data-astryx-story=tool buttons)", app.tapOn(layer, music))
        assertTrue("the music list never opened as a popup (data-astryx-story-popup)", app.waitFor(15_000) {
            app.eval("document.documentElement.classList.contains('astryx-story-popup-open')", layer) == "true"
        })
        Thread.sleep(1500)
        assertFalse("the keyboard came up with the music list (story_layout.js: the popup's focused search box)", app.keyboardShown())
        app.eval("document.querySelector('[data-astryx-story=actions] [role=button]').click(); 1", layer)
        assertTrue("a tap on Discard didn't close the music list (its close button, found at the popup's top right)",
            app.waitFor(5_000) {
                app.eval("document.documentElement.classList.contains('astryx-story-popup-open')", layer) == "false"
            })
        assertEquals("the tap on Discard went through with the music list open", "false", app.eval(
            "${shownJs("[role=dialog]")}.length > 0", layer
        ))
    }

    @Test
    fun theStoryEditorsShare_saysWhenItsBusy_asStoryPostingReadsIt() {
        // story_posting.js knows a story is posting by Share to story's aria-busy (in the bottom
        // row story_layout.js marks): "true" while it posts, "false" otherwise (read on the emulator
        // 2026-11-02 with every request held). Here, never pressed: it's there and "false".
        val layer = shareToStory()
        assertStoryEditorLaidOut(layer)
        assertEquals("Share to story has no aria-busy in story_layout.js's bottom row (story_posting.js reads it)",
            "\"false\"", app.eval(
                "(function () { var b = document.querySelector('[data-astryx-story=actions] [aria-busy]');" +
                    " return b ? b.getAttribute('aria-busy') : 'none'; })()", layer
            ))
        assertEquals("story_posting.js didn't run on the story creator", "true",
            app.eval("window.__astryxStoryPosting === true", layer))
    }

    @Test
    fun aPostedStorysNotification_opensYourStoriesInTheLayer() {
        // A tap on "Your story is posted" (its notification or the snackbar's View): Facebook's
        // stories page loaded in the layer (OWN_STORY_URL, a full load the app's routing lets stay),
        // with the Add to story link open_own_story.js finds the user's own card by.
        open("https://m.facebook.com/")
        app.start(Posting.ACTION_VIEW_STORY)
        assertTrue({ "the notification didn't open Facebook's stories page in the layer (${appState()})" }, app.waitFor(30_000) {
            app.layerWebView()?.let { app.url(it).startsWith("https://www.facebook.com/stories") } == true
        })
        val layer = app.layerWebView()!!
        assertTrue({ "Facebook's stories page has no Add to story link, which open_own_story.js finds your card by " +
            "(${app.eval(STORIES_SHAPE_JS, layer)})" }, app.waitFor(45_000) {
            app.eval(ADD_TO_STORY_SHOWN_JS, layer) == "true"
        })
        untestable("the test account has no story of its own: that open_own_story.js opens it from the notification wasn't checked")
    }

    @Test
    fun facebooksStoriesPage_afterAStory_showsYourStoriesOrClosesTheStoryScreen() {
        // After Share to story the creator moves in-page to Facebook's stories page (seen on a
        // Galaxy A56, 2026-10-27; nothing is posted here): that page must still be at
        // www.facebook.com/stories, with the Add to story link open_own_story.js finds the user's
        // own card by; the user's stories open there (laid out full screen, layer_story_viewer.js)
        // and Back closes the story screen, or, with no story of the account's own, it closes at once.
        val layer = shareToStory()
        // With the photo still waiting, the stories page would open the creator again for it.
        assertTrue("the story creator never took the shared photo (share_media.js)", app.waitFor(60_000) {
            !ShareMediaQueue.pending(ShareTarget.STORY)
        })
        app.eval(STORIES_PAGE_FETCH_JS, layer)
        var stories = ""
        app.waitFor(30_000) {
            stories = app.eval("window.__astryxStoriesPage || ''", layer).trim('"')
            stories.isNotEmpty()
        }
        assertEquals("Facebook's stories page isn't at www.facebook.com/stories (status and address after redirects)",
            "200 /stories", stories)
        // The real page in the layer, loaded by the WebView itself: through the app's routing a full
        // load of it would close the layer (Share moves there in-page).
        app.onActivity { layer.loadUrl("https://www.facebook.com/stories/") }
        assertTrue({ "Facebook's stories page has no Add to story link, which open_own_story.js finds your card by " +
            "(${app.eval(STORIES_SHAPE_JS, layer)})" }, app.waitFor(45_000) {
            app.eval(ADD_TO_STORY_SHOWN_JS, layer) == "true"
        })
        // The address changes in-page, as Share's move does: the app reads it as Share's.
        app.eval("history.pushState({}, '', '/stories'); 1", layer)
        var opened = false
        assertTrue({ "the story screen neither showed your stories nor closed on Facebook's stories page " +
            "(${app.eval(STORIES_SHAPE_JS, layer)}; ${appState()})" }, app.waitFor(20_000) {
            opened = app.layerOpen() && app.eval("window.__astryxSharedStoryOpen === true", layer) == "true"
            opened || !app.layerOpen()
        })
        if (!opened) {
            untestable("the test account has no story of its own: only checked that the stories page closes the story screen")
            return
        }
        // Laid out at phone width only: the creator's wide layout (story_layout.js's viewport) can
        // leave this full load wider than that, while Share's in-page move keeps the creator's.
        val width = app.eval("innerWidth", layer).toFloatOrNull() ?: 0f
        if (width < 720) {
            assertTrue("your stories aren't laid out full screen (layer_story_viewer.js)", app.waitFor(10_000) {
                app.eval("document.documentElement.classList.contains('astryx-story-viewer')", layer) == "true"
            })
        } else {
            gap("stories-width", "the stories page loaded ${width.toInt()} px wide: the full-screen layout wasn't checked")
        }
        app.pressBack()
        assertTrue({ "Back didn't close the story screen (${appState()})" }, app.waitFor { !app.layerOpen() })
    }

    @Test
    fun sendAsAMessage_opensTheChatList_andTheChatPickedGetsThePostsLink() {
        // A post's Share > Send as a message hands the post to the Messenger app
        // (intent://share/?link=<the post>…, messengerShareLink), which the app opens as the chat
        // list in the Messages layer; the chat the user opens gets the post's link in its message box
        // (put_link_in_chat.js). That part needs the test chat (-e fbChat, local only). Nothing is
        // sent: the box is emptied again.
        runBlocking { SettingsDataStore(app.context).setMessagesDesktop(true) }
        app.shell("logcat -c")
        open("https://m.facebook.com/")
        awaitPage("the feed has no post with a Share button (its icon, U+F037A)", "!!(${iconActionJs(SHARE_ICON)})")
        eval(RECORD_WINDOW_OPEN_JS)
        // Real taps: on GitHub's emulator (Android 34) a script's click on Send as a message opened
        // nothing (2026-10-28), Facebook's window.open wanting a user's tap. A tap on Share right as the
        // feed appears can go unanswered, and some posts' sheets have no Send as a message: every 4 s
        // the next post's Share is tapped (a tap on a sheet left open closes it first).
        var sharedAt = 0L
        var shares = 0
        var sheet = ""
        val main = app.mainWebView()
        val sent = app.waitFor(30_000) {
            if (app.tapOn(main, iconActionJs(MESSENGER_ICON))) return@waitFor true
            if (System.currentTimeMillis() - sharedAt > 4000) {
                sheet = eval(SHEET_ITEMS_JS).trim('"')
                app.tapOn(main, iconActionJs(SHARE_ICON, index = shares++))
                sharedAt = System.currentTimeMillis()
            }
            false
        }
        assertTrue("no post's Share sheet had Send as a message (its Messenger icon, U+F3031; $shares Share taps). " +
            "The last sheet: ${sheet.ifEmpty { "none" }}", sent)
        // The app read the post from Facebook's link (messengerShareLink) and opened the chat list for
        // it (MessagesLayer logs it). What the page opened is named on failure.
        val waiting = app.waitFor(30_000) {
            app.layerOpen() && app.layerWebView()?.let { app.url(it).contains("/messages") } == true &&
                logLines("Astryxbook").any { "Link to send: waiting for a chat" in it }
        }
        if (!waiting) {
            val opened = runCatching { eval("window.__canaryOpened || ''").trim('"') }.getOrDefault("")
            fail("Send as a message didn't open the chat list with the post to send (messengerShareLink: Facebook's " +
                "link changed?). The page opened: ${opened.replace(Regex("\\d{6,}"), "N").ifEmpty { "nothing seen" }} " +
                "(${appState()})")
        }
        val layer = app.layerWebView()!!
        val chat = InstrumentationRegistry.getArguments().getString("fbChat")?.trim()?.takeIf { it.isNotEmpty() }?.let { chatPath(it) }
        if (chat == null) {
            untestable("no test chat (-e fbChat): the post's link in a chat's message box wasn't checked")
            return
        }
        // Picked from the chat list, as the user would (chatShownJs taps its row).
        assertTrue({ "the test chat never showed in the Messages layer (${layerShape(layer)})" },
            app.waitFor(45_000) { app.eval(chatShownJs(chat), layer) == "true" })
        // A user's tap on the box gives the page the focus the script needs (the row was clicked by script).
        assertTrue("the chat's message box couldn't be tapped", app.tapOn(layer, MESSAGE_BOX_FIND_JS))
        val tappedAt = System.currentTimeMillis()
        val placed = app.waitFor(20_000) {
            logLines("Astryxbook").any { "Link to send: in the chat's message box" in it }
        }
        // About 0.4 s on the emulator (2026-10-28; 4 s before the page watched for the box).
        val took = System.currentTimeMillis() - tappedAt
        if (placed && took > 2000) note("the post's link took ${took / 1000.0} s to reach the chat's message box")
        // Never sent: emptied whatever happened.
        emptyMessageBox()
        assertTrue("the chat's message box never got the post's link (put_link_in_chat.js; box: " +
            "${app.eval(MESSAGE_BOX_TEXT_JS, layer).replace(Regex("\\d{6,}"), "N")})", placed)
        assertTrue("the post's link was left in the chat's message box", app.waitFor(5_000) {
            app.eval("($MESSAGE_BOX_TEXT_JS).trim() === ''", layer) == "true"
        })
    }

    @Test
    fun aChatsUnsentMessage_isKeptOverBackAndReturn() {
        // A message typed and not sent stays in the chat's box when the user goes back (to the chat
        // list, or out of Messages) and comes back to the chat. Nothing is sent: typed without Enter,
        // and the box is emptied again.
        val chat = testChat()
        var layer = openChatInTheLayer(chat)
        // The layer's page takes the focus as it loads (for chat_box.js): a chat opened without a
        // kept message doesn't bring the keyboard up by itself.
        Thread.sleep(2000)
        assertFalse("the keyboard came up as the chat opened, untapped", app.keyboardShown())
        assertTrue("the chat's message box couldn't be tapped", app.tapOn(layer, MESSAGE_BOX_FIND_JS))
        try {
            // Typed once the box has the focus (typed right after the tap, its first letters were lost).
            assertTrue("the tapped message box never took the focus", app.waitFor(5_000) {
                app.eval("document.activeElement === $MESSAGE_BOX_FIND_JS", layer) == "true"
            })
            Thread.sleep(500)
            app.shell("input text $DRAFT")
            assertTrue({ "the typed text never reached the chat's message box (box: ${app.eval(MESSAGE_BOX_TEXT_JS, layer)})" }, app.waitFor(10_000) { boxHoldsDraft(layer) })
            backToChatList(layer, chat)
            assertTrue({ "the chat never showed again from the list (${layerShape(layer)})" },
                app.waitFor(30_000) { app.eval(chatShownJs(chat), layer) == "true" })
            assertTrue({ "the unsent message was gone after Back to the chat list and back to the chat " +
                "(box: ${app.eval(MESSAGE_BOX_TEXT_JS, layer)})" }, app.waitFor(10_000) { boxHoldsDraft(layer) })
            backToChatList(layer, chat)
            app.pressBack()
            assertTrue("Back on the chat list didn't close the Messages layer", app.waitFor(15_000) { !app.layerOpen() })
            layer = openChatInTheLayer(chat)
            assertTrue({ "the unsent message was gone after leaving Messages and opening the chat again " +
                "(${draftState(layer)})" }, app.waitFor(10_000) { boxHoldsDraft(layer) })
        } finally {
            app.layerWebView()?.let { box -> if (app.tapOn(box, MESSAGE_BOX_FIND_JS)) emptyMessageBox() }
        }
    }

    // Back from the chat to its list, as the user does: the first Back may only close the keyboard.
    private fun backToChatList(layer: WebView, chat: String) {
        app.pressBack()
        if (app.waitFor(3_000) { app.eval(chatListShownJs(chat), layer) == "true" }) return
        app.pressBack()
        assertTrue({ "Back didn't show the chat list (${layerShape(layer)})" },
            app.waitFor(15_000) { app.eval(chatListShownJs(chat), layer) == "true" })
    }

    // For a failure: the box, what chat_box.js kept, and whether the page has the focus it needs.
    private fun draftState(layer: WebView) = app.eval(
        "'box: ' + JSON.stringify($MESSAGE_BOX_TEXT_JS) + ', kept: ' + localStorage.getItem('astryxChatDrafts')" +
            " + ', focus: ' + document.hasFocus() + ', chat_box.js: ' + !!window.__astryxChatBox", layer
    ).replace(Regex("\\d{6,}"), "N")

    private fun boxHoldsDraft(layer: WebView) = app.eval("($MESSAGE_BOX_TEXT_JS).indexOf('$DRAFT') >= 0", layer) == "true"

    // Empties the focused message box (Ctrl+A, Delete): never sent.
    private fun emptyMessageBox() {
        app.shell("input keycombination 113 29")
        app.shell("input keyevent 67")
    }

    @Test
    fun theFeed_hasItsAdsPixelBlocked() {
        // Every full m.facebook.com load adds Facebook's Google Ads pixel frames
        // (www.fbsbx.com/paid_ads_pixel/), which RequestBlockingClient answers with an empty 204.
        val before = adsPixelBlocks.get()
        openFeed()
        Thread.sleep(5000) // the pixel's frames come after the feed
        val frames = eval(FRAMES_JS).trim('"')
        val blocked = adsPixelBlocks.get() - before
        if (GOOGLE_ADS_FRAME.containsMatchIn(frames)) {
            fail("the feed has frames from Google's ad hosts: RequestBlockingClient (isAdsPixelUrl) no longer " +
                "catches Facebook's ads pixel. Frames: $frames")
        }
        if (blocked == 0) {
            if ("paid_ads_pixel" in frames) {
                fail("the ads pixel's frames are on the feed but RequestBlockingClient answered none of their " +
                    "requests (isAdsPixelUrl). Frames: $frames")
            }
            gap("ads-pixel", "no ads pixel on the feed: Facebook no longer adds www.fbsbx.com/paid_ads_pixel/ frames, or " +
                "moved them. Frames: ${frames.ifEmpty { "none" }}")
        }
    }

    @Test
    fun aPhotosDesktopPage_namesThePostItsTilesShow() {
        // memory_photos.js opens a memory's photo in its post, which PhotoPost reads from the
        // desktop photo page's tracking data (top_level_post_id, photo_attachments_list). Checked
        // on a public post with three photos, memories being rare.
        val reply = AtomicReference<String>()
        lookUpPhotoPost(PUBLIC_POST_PHOTO) { reply.set(it) }
        if (!app.waitFor(45_000) { reply.get() != null }) {
            val log = runCatching { logLines("Astryxbook").filter { "Photo post of" in it }.takeLast(3) }.getOrDefault(emptyList())
            fail("the desktop photo page no longer names its post (PhotoPost: top_level_post_id, " +
                "content_owner_id_new, photo_attachments_list): a memory's photos open one at a time. " +
                "The app's log: ${log.joinToString(" | ").replace(Regex("\\d{6,}"), "N").ifEmpty { "nothing" }}")
        }
        val post = JSONObject(reply.get())
        assertTrue("PhotoPost named another post: ${post.getString("url").replace(Regex("\\d{6,}"), "N")}",
            post.getString("url").endsWith("/posts/$PUBLIC_POST/"))
        assertEquals("PhotoPost put the photo at the wrong tile", PUBLIC_POST_PHOTO_INDEX, post.getInt("index"))
    }

    @Test
    fun aReel_showsNoOpenAppButton() {
        openPlayingReel()
        Thread.sleep(3000)
        val parts = eval(OPEN_APP_JS).trim('"').split('|')
        val shown = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val hidden = parts.getOrNull(1)?.toIntOrNull() ?: 0
        if (shown > 0) {
            fail("Facebook's Open app button shows on the reel: scripts.js hideOpenAppButtons no longer finds it " +
                "(by its icon, U+F196C in div.fl.ac span). The button: ${parts.getOrElse(2) { "" }}")
        }
        if (hidden == 0) gap("open-app-button", "no Open app button on the reel: hideOpenAppButtons had nothing to hide")
    }

    @Test
    fun theFeed_isLaidOutAsTextWrapExpects() {
        // text_wrap.js (Wrap text when zoomed) relies on the server's layout: text blocks are
        // white-space: pre with the line breaks in the text, inside boxes of a fixed inline height.
        open("https://m.facebook.com/")
        awaitPage("the feed never loaded", "document.querySelectorAll('div.native-text').length > 0")
        eval("window.scrollBy(0, window.innerHeight); 1")
        Thread.sleep(2000)
        val counts = eval(TEXT_LAYOUT_JS).trim('"').split('|').map { it.toIntOrNull() ?: 0 }
        val blocks = counts.getOrElse(0) { 0 }
        val pre = counts.getOrElse(1) { 0 }
        val broken = counts.getOrElse(2) { 0 }
        val sized = counts.getOrElse(3) { 0 }
        assertTrue("no text blocks (div.native-text) on the feed (${pageShape()})", blocks > 0)
        assertTrue("the feed's text blocks are no longer white-space: pre ($pre of $blocks): text_wrap.js joins " +
            "and re-wraps only server-broken text", pre * 2 >= blocks)
        assertTrue("no feed text block sits in a box of a fixed inline height ($sized of $blocks): text_wrap.js " +
            "grows those boxes as the text wraps", sized > 0)
        if (broken == 0) gap("text-wrap-breaks", "no feed text block had the server's line breaks in it ($pre white-space: pre blocks)")
    }

    @Test
    fun pageZoom_laysTheFeedOutForTheZoomedWidth() {
        runBlocking { SettingsDataStore(app.context).setTextZoom(PAGE_ZOOM) }
        try {
            openFeed()
            // The server lays a page out for the vpd cookie written as the page before it loaded.
            eval("location.reload(); 1")
            Thread.sleep(3000)
            awaitPage("the feed never loaded again", FEED_SHOWN_JS)
            Thread.sleep(2000)
            val parts = eval(ZOOM_STATE_JS).trim('"').split('|')
            val z = parts.take(4).map { it.toDoubleOrNull() ?: 0.0 }
            val outer = z.getOrElse(0) { 0.0 }
            val inner = z.getOrElse(1) { 0.0 }
            val scale = z.getOrElse(2) { 0.0 }
            val laidOut = z.getOrElse(3) { 0.0 }
            val vpdWidths = parts.getOrElse(4) { "" }.split(',').filter { it.isNotEmpty() }
            val zoom = PAGE_ZOOM.toInt() / 100.0
            val expected = Math.round(outer / zoom).toDouble()
            assertTrue(
                "page_zoom.js's viewport no longer takes: the page is ${inner.toInt()} px wide at " +
                    "${"%.2f".format(scale)}x, not ${expected.toInt()} px at ${zoom}x",
                Math.abs(inner - expected) <= 2 && Math.abs(scale - zoom) < 0.05
            )
            assertTrue(
                "no vpd cookie reports the zoomed width (${vpdWidths.joinToString().ifEmpty { "no vpd" }} px, not " +
                    "${expected.toInt()}): Facebook no longer writes it as vpd=v1;<height>x<width>x<density> (page_zoom.js)",
                vpdWidths.any { w -> w.toDoubleOrNull()?.let { Math.abs(it - expected) <= 2 } == true }
            )
            // A host-only vpd that PiP left on m.facebook.com shadows the app's (CLAUDE.md).
            vpdWidths.filter { w -> w.toDoubleOrNull()?.let { it < expected * 0.6 } == true }.takeIf { it.isNotEmpty() }?.let {
                note("a PiP-narrow vpd cookie (${it.joinToString()} px wide) sits beside the zoomed one")
            }
            assertTrue(
                "m.facebook.com laid the feed out ${laidOut.toInt()} px wide in a ${inner.toInt()} px viewport: its " +
                    "server no longer follows the vpd cookie",
                laidOut <= inner + 4
            )
        } finally {
            // Facebook writes the window's own size into vpd again as the next page loads.
            runBlocking { SettingsDataStore(app.context).setTextZoom(TextZoom.DEFAULT) }
            app.finish()
            app.start()
            app.waitFor(30_000) { app.webViews().isNotEmpty() && eval("document.readyState") == "\"complete\"" }
        }
    }

    @Test
    fun holdingAPostsText_copiesIt_butNotItsName() {
        openFeed()
        val clipboard = app.context.getSystemService(ClipboardManager::class.java)
        fun clip() = app.onActivity { clipboard.primaryClip?.getItemAt(0)?.text?.toString() }
        fun markClipboard() = app.onActivity { clipboard.setPrimaryClip(ClipData.newPlainText("canary", CLIP_MARK)) }
        markClipboard()
        // A post's body by copy_post_text.js's own rule, and the name above it: its post's first text.
        // Scrolled down a screen at a time meanwhile: Home drew only its top, a video and no post text,
        // for 30 s once (2026-11-13), and draws more as it's scrolled.
        val body = "[].filter.call(document.querySelectorAll('[data-mcomponent=\"TextArea\"]'), __astryxCopyPostText.isPostBody)[0]"
        assertTrue({ "no post's text on the feed counts as its body (copy_post_text.js isPostBody: a post's first text " +
            "as wide as the post, before its photos; ${pageShape()})" }, app.waitFor(30_000) {
            eval("!!($body)") == "true" || false.also { scrollDown() }
        })
        // The first post whose body has a name above it (its post's first text): some posts on the feed
        // have none (the first one, now and then, 2026-11-12). Marked again if the page was replaced
        // meanwhile (Facebook reloads Home a moment after the app starts).
        fun markPost() = eval(
            "(function () { var bodies = [].filter.call(document.querySelectorAll('[data-mcomponent=\"TextArea\"]'), __astryxCopyPostText.isPostBody);" +
                " for (var i = 0; i < bodies.length; i++) { var b = bodies[i], row = b;" +
                " while (row.parentElement.getAttribute('data-type') !== 'vscroller') row = row.parentElement;" +
                " var name = [].filter.call(row.querySelectorAll('[data-mcomponent=\"TextArea\"]'), function (t) { return /\\S/.test(t.textContent); })[0];" +
                " if (name === b) continue;" +
                " window.__canaryBody = b; window.__canaryName = name;" +
                " window.__canaryStart = Array.from(b.textContent.replace(/\\s+/g, ' ').trim()).slice(0, 15).join(''); return true; }" +
                " return false; })()"
        ) == "true"
        assertTrue({ "no post on the feed has a name above its body: the name isn't text any more (${pageShape()})" },
            app.waitFor(10_000) { markPost() })
        // The page's copy calls to the app, for a failure: whether the script copied (the app's side
        // failed) or not (the page's).
        eval("window.__canaryCopies = []; var post = window.AstryxPage.postMessage.bind(window.AstryxPage);" +
            " window.AstryxPage.postMessage = function (m) { try { var d = JSON.parse(m); if (d.call === 'copyText')" +
            " __canaryCopies.push(d.text.slice(0, 30)); } catch (e) {} return post(m); }; 1")
        fun holdBody(): Boolean {
            if (eval("document.contains(window.__canaryBody)") != "true") markPost()
            val start = org.json.JSONArray("[${eval("window.__canaryStart")}]").getString(0)
            app.tapOn(app.mainWebView(), "window.__canaryBody", holdMs = LONG_PRESS_MS)
            return app.waitFor(10_000) { clip()?.replace(Regex("\\s+"), " ")?.startsWith(start) == true }
        }
        // Held once more where the first hold copied nothing (once in the daily check, 2026-11-11;
        // passed when run again): a second miss is the script's.
        var copied = holdBody()
        if (!copied) {
            copied = holdBody()
            if (copied) note("holding a post's text copied it only the second time")
        }
        assertTrue({ "holding a post's text didn't copy it (copy_post_text.js; the page asked to copy " +
            "${eval("JSON.stringify(window.__canaryCopies)")}, the clipboard has \"${clip()}\"; ${pageShape()})" }, copied)
        // The name last: held, a Page's name opens Facebook's own card of the Page over the lower half
        // of the screen, and a hold after it landed on the card (2026-11-13, a BBC News post).
        markClipboard()
        if (eval("document.contains(window.__canaryName)") != "true") markPost()
        app.tapOn(app.mainWebView(), "window.__canaryName", holdMs = LONG_PRESS_MS)
        Thread.sleep(2000)
        assertEquals("holding a post's name copied it", CLIP_MARK, clip())
    }

    @Test
    fun theFeed_showsNoGetTheAppSheet() {
        // Facebook's "Facebook is better on the app" sheet comes up over the feed now and then;
        // scripts.js (dismissAppPrompt) presses it away.
        openFeed()
        Thread.sleep(8000)
        val sheet = eval(APP_SHEET_JS).trim('"')
        if (sheet.isNotEmpty()) {
            fail("Facebook's \"better on the app\" sheet stayed over the feed: scripts.js dismissAppPrompt no longer " +
                "presses it away (a .dialog-screen .bottom.fixed-container with one h1, two buttons and a picture). " +
                "The sheet: $sheet")
        }
    }

    @Test
    fun startOnFeeds_pressesTheMenusFeedsEntry() {
        open("https://m.facebook.com/bookmarks/#astryx-feeds")
        val pressed = app.waitFor(30_000) {
            eval("window.__astryxFeeds === true && location.pathname === '/'") == "true"
        }
        if (!pressed) fail("open_feeds.js never found the menu's Feeds entry (its icon or label) (${pageShape()})")
    }

    @Test
    fun facebookNotifications_readTheCountsFromTheTabBar() {
        val html = FacebookCountsWorker.fetchPage(app.context)
        assertNotNull("m.facebook.com/notifications/ couldn't be fetched (FacebookCountsWorker)", html)
        assertNotNull("no tab bar counts in m.facebook.com/notifications/ (FacebookCounts.parse)", FacebookCounts.parse(html!!))
    }

    @Test
    fun hideStoriesSuggestedPeopleAndReels_hideWhatTheFeedShows() {
        // hide_stories.js, hide_suggested.js, hide_pymk.js and hide_reels.js find their boxes by
        // Facebook's markup (data-srat="43", a "•" text span, .hscroller, the reels icon); each is
        // found here by what the user sees instead (Create story, Follow / Join, "People you may
        // know", reel links), and must be hidden.
        runBlocking {
            SettingsDataStore(app.context).apply {
                setHideStories(true); setHideSuggested(true); setHidePeopleYouMayKnow(true); setHideReels(true)
            }
        }
        openFeed()
        Thread.sleep(3000)
        var seen = FeedExtras.parse(eval(FEED_EXTRAS_JS))
        for (screen in 1..FEED_SCREENS) {
            scrollDown()
            seen = FeedExtras.parse(eval(FEED_EXTRAS_JS))
        }
        val missed = listOfNotNull(
            "the story tray's Create story (hide_stories.js: MContainer[data-srat=\"43\"])".takeIf { seen.storyTrayShown },
            "${seen.suggested.shown} suggested posts with Follow / Join (hide_suggested.js: a \"•\" span in a TextArea)"
                .takeIf { seen.suggested.shown > 0 },
            "${seen.pymk.shown} People you may know boxes (hide_pymk.js: .hscroller in a tracked box)".takeIf { seen.pymk.shown > 0 },
            "${seen.reels.shown} reels boxes (hide_reels.js: the reels icon in .fl.ac .native-text)".takeIf { seen.reels.shown > 0 },
        )
        if (missed.isNotEmpty()) fail("shown on the feed with their Hide settings on: ${missed.joinToString("; ")} (${seen.shape})")
        if (seen.suggested.hidden == 0) gap("suggested-posts", "no suggested posts on the feed in $FEED_SCREENS screens: not checked")
        // Facebook hasn't shown the test account these boxes (FORK_CHANGES' Testing).
        listOf("People you may know" to seen.pymk, "reels boxes" to seen.reels)
            .filter { it.second.hidden == 0 }
            .takeIf { it.isNotEmpty() }
            ?.let { none -> untestable("no ${none.joinToString(", ") { it.first }} on the feed in $FEED_SCREENS screens: not checked") }
    }

    @Test
    fun theFeed_asksForMorePostsBeforeItsLoadingRowShows() {
        // feed_prefetch.js: Facebook asks for the next posts when the feed list's loading row comes
        // on screen; the app tells it so while the row is still up to thirty screens below, so the posts
        // are there before the user scrolls to the grey placeholder. With suggested posts hidden,
        // as the phone where it was found (2026-10-30).
        runBlocking { SettingsDataStore(app.context).setHideSuggested(true) }
        openFeed()
        // The first batch's posts keep coming for a few seconds: counted once they stop.
        var feed = FeedLoading.parse(eval(FEED_LOADING_JS))
        for (second in 1..15) {
            Thread.sleep(1500)
            val now = FeedLoading.parse(eval(FEED_LOADING_JS))
            if (now.posts == feed.posts) break
            feed = now
        }
        if (feed.loaderBelow == null) {
            fail("no loading row in the feed list (a [data-type=vscroller] child with " +
                "data-on-first-visibility-action-id): feed_prefetch.js has nothing to watch (${eval(FEED_LOADING_JS)})")
        }
        val firstPosts = feed.posts
        val atStart = feed
        // A first batch shorter than the screen (the test account's feed with its suggested posts
        // hidden, some runs, 2026-11-14: "at most -466 px below the window" three runs in a row) has
        // its loading row on screen from the start: there's no early to check.
        if (atStart.loaderBelow!! <= 0) {
            gap("feed-prefetch", "the feed's first batch ($firstPosts posts) ended on screen, its loading row " +
                "${atStart.loaderBelow} px below the window: that feed_prefetch.js asks early wasn't checked")
            return
        }
        for (screen in 1..FEED_SCREENS) {
            if (feed.prefetched > 0 && feed.posts > firstPosts) break
            scrollDown()
            feed = FeedLoading.parse(eval(FEED_LOADING_JS))
        }
        assertTrue("feed_prefetch.js never passed the loading row on to Facebook early (${eval(FEED_LOADING_JS)})",
            feed.prefetched > 0)
        assertTrue("feed_prefetch.js passed the loading row on only once it was on screen " +
            "(at most ${feed.prefetchedBelow} px below the window; at the start $atStart)", (feed.prefetchedBelow ?: 0) > 0)
        // The test account's feed stopped after one batch, in Chrome too (2026-10-30).
        if (feed.posts <= firstPosts) {
            untestable("the test account's feed got no second batch (${feed.posts} posts): that the next posts " +
                "come before the placeholder shows wasn't checked")
        }
    }

    // The feed list's loading (FEED_LOADING_JS): its posts, how far below the window its loading
    // row is (null without one), and feed_prefetch.js's early passes and the farthest one's distance.
    private data class FeedLoading(val posts: Int, val loaderBelow: Int?, val prefetched: Int, val prefetchedBelow: Int?) {
        companion object {
            fun parse(raw: String): FeedLoading {
                val parts = raw.trim('"').split('|')
                fun at(i: Int) = parts.getOrNull(i)?.toIntOrNull()
                return FeedLoading(at(0) ?: 0, at(1), at(2) ?: 0, at(3))
            }
        }
    }

    @Test
    fun backOnTheFeed_scrollsToTheTop_thenLeavesTheApp() {
        // scripts.js backHandlerNB: on the feed (window.isFeed, Facebook's tab bar), Back scrolls to
        // the top first and then sends the app to the background. With isFeed lost, Back on the
        // feed did nothing (no page to go back to) or left the app at once.
        openFeed()
        // The tab bar can come after the feed's first posts.
        if (!app.waitFor(30_000) { eval("window.isFeed()") == "true" }) {
            fail("scripts.js isFeed() doesn't see the feed as the feed (hasHomeTabs: Home's tab selected and an icon, " +
                "or the Home button's icon) (tabs: ${eval(TABS_SHAPE_JS)}; ${pageShape()})")
        }
        eval("window.scrollBy(0, window.innerHeight * 2); 1")
        Thread.sleep(1500)
        app.pressBack()
        assertTrue({ "Back on the scrolled feed didn't scroll it to the top (scrollY ${eval("scrollY")})" }, app.waitFor(5_000) {
            eval("scrollY") == "0"
        })
        assertTrue("Back scrolling the feed up also left the app", !app.isInBackground())
        Thread.sleep(1000)
        app.pressBack()
        assertTrue("Back at the top of the feed didn't send the app to the background", app.waitFor(5_000) { app.isInBackground() })
    }

    @Test
    fun stickyNavbar_keepsTheTabBarOnScreen_downTheFeed() {
        runBlocking { SettingsDataStore(app.context).setStickyNavbar(true) }
        openFeed()
        for (screen in 1..3) {
            scrollDown(1500)
        }
        val bar = eval(TAB_BAR_JS).trim('"')
        assertTrue("the tab bar left the screen down the feed with Sticky navbar on (sticky_navbar.js: " +
            "div[role=tablist][data-mcomponent=MContainer].m and the vscroller) (tab bar: $bar, ${pageShape()})",
            bar.startsWith("on "))
    }

    @Test
    fun theMessagesTab_opensMessagesInTheLayer() {
        // messages_tab.js sends the Messages tab (its English label or icon) straight to
        // /messages/, which the app opens in the Messages layer; without it the tab goes through
        // Facebook's fb-messenger:// link, which the app intercepts too, so the layer is checked.
        runBlocking { SettingsDataStore(app.context).setMessagesDesktop(true) }
        openFeed()
        assertTrue("messages_tab.js never ran", app.waitFor(30_000) { eval("window.__mbMessagesTabHooked === true") == "true" })
        val tab = "${shownJs("[role=tab]")}.filter(function (t) { return /^messages\\b/i.test(t.getAttribute('aria-label') || ''); })[0]"
        if (!app.waitFor(20_000) { app.tapOn(app.mainWebView(), tab) }) {
            fail("no Messages tab (role=tab, aria-label \"messages, …\") on the feed: messages_tab.js finds it by that label " +
                "or its icon (tabs: ${eval("[].map.call(document.querySelectorAll('[role=tab]'), function (t) { return t.getAttribute('aria-label'); }).join(' | ')")})")
        }
        assertTrue({ "the Messages tab didn't open Messages in the layer (${appState()})" }, app.waitFor(30_000) {
            app.layerWebView()?.let { app.layerOpen() && app.url(it).contains("/messages") } == true
        })
    }

    @Test
    fun keepScreenOnWhileVideo_keepsItOnWhileAReelPlays() {
        // video_playing.js reports a playing video (any shown <video> past readyState 2) and the app
        // keeps the screen on (the host view's keepScreenOn).
        runBlocking { SettingsDataStore(app.context).setKeepScreenOn(KeepScreenOn.WHILE_VIDEO) }
        openPlayingReel()
        val keptOn = {
            app.onActivity { activity ->
                fun any(v: android.view.View): Boolean =
                    v.keepScreenOn || (v is android.view.ViewGroup && (0 until v.childCount).any { any(v.getChildAt(it)) })
                any(activity.window.decorView)
            }
        }
        assertTrue({ "the screen isn't kept on while the reel plays (video_playing.js: ${eval(VIDEO_STATE_JS)})" },
            app.waitFor(15_000) { keptOn() })
        eval("[].forEach.call(document.querySelectorAll('video'), function (v) { v.pause(); }); 1")
        assertTrue({ "the screen stayed kept on with the reel paused (${eval(VIDEO_STATE_JS)})" },
            app.waitFor(15_000) { !keptOn() })
    }

    @Test
    fun aGroupsTopBar_hasTheSettingsGear_inItsIconsColour() {
        // Facebook draws a group without its tab bar (opened from a notification or a link alike), so
        // the gear scripts.js puts in the group's own top bar is the page's only way to Settings. Its
        // ⋯ and Search are items of the bar, not one box (findPageBar; PageTitleJsTest), and white
        // on the group's colour.
        openFromFeed(TEST_GROUP_URL, "the test group", "location.pathname.indexOf('/groups/') === 0")
        val gear = "document.getElementById('custom-settings-btn-page')"
        assertTrue({ "no Settings gear in the group's top bar (scripts.js findPageBar) (${pageShape()})" }, app.waitFor(10_000) {
            eval("!!$gear && $gear.getClientRects().length > 0") == "true"
        })
        assertEquals("the gear isn't between the group's title and its buttons, in their row (${pageShape()})", "true", eval(
            "(function (g, b, t) { return t.right <= g.left + 1 && g.right <= b.left + 1 && Math.abs(g.top - b.top) < 2; })(" +
                "$gear.getBoundingClientRect(), $gear.nextElementSibling.getBoundingClientRect(), " +
                "$gear.previousElementSibling.getBoundingClientRect())"
        ))
        assertEquals("the gear isn't drawn in the colour of the bar's icons", "true", eval(
            "(function (icon) { return !!icon && getComputedStyle(icon).color === getComputedStyle($gear.querySelector('svg')).fill; })(" +
                "[].filter.call($gear.nextElementSibling.querySelectorAll('span'), function (s) { return s.textContent.trim(); })[0])"
        ))
    }

    @Test
    fun aGroup_hasHomesTabBar_underItsTopBar_andItsTabsOpenTheirPages() {
        // m.facebook.com draws a group with no tab bar; tab_bar_copy.js keeps the tab bar from the
        // pages that have one and draws it under the group's top bar (TabBarCopyJsTest). A real tap
        // on its Friends opens Friends, and Back comes back to the group with the bar.
        var homeTabs = ""
        openFromFeed(TEST_GROUP_URL, "the test group", "location.pathname.indexOf('/groups/') === 0") {
            homeTabs = eval(TAB_KEYS_JS)
        }
        assertHomesTabBarCopied("the group", homeTabs)
        assertTrue("the tab bar's Friends couldn't be tapped",
            app.tapOn(app.mainWebView(), "$TAB_BAR_COPY_JS.querySelector('[data-astryx-tab=friends]')", scroll = false))
        assertTrue({ "the tab bar's Friends didn't open Friends (${pageShape()})" }, app.waitFor(30_000) {
            eval("location.pathname.indexOf('/friends') === 0") == "true"
        })
        app.pressBack()
        assertTrue({ "Back from Friends didn't bring the group back with its tab bar (${pageShape()})" }, app.waitFor(30_000) {
            eval("location.pathname.indexOf('/groups/') === 0 && !!$TAB_BAR_COPY_JS") == "true"
        })
    }

    @Test
    fun aPageAndAProfile_haveHomesTabBar_underTheirTopBar() {
        // A Page and a profile are drawn with no tab bar too, their sections' tabs (Posts, About)
        // in its place: tab_bar_copy.js draws Home's under their top bar, and never takes their
        // sections for it.
        var homeTabs = ""
        openPublicPage { homeTabs = eval(TAB_KEYS_JS) }
        assertHomesTabBarCopied("the Page", homeTabs)
        loadInMain("https://m.facebook.com/profile.php")
        awaitPage("your profile never loaded", "location.pathname === '/profile.php' && $FEED_SHOWN_JS")
        assertHomesTabBarCopied("your profile", homeTabs)
    }

    // tab_bar_copy.js's copy of Home's tab bar on [where]: every one of Home's tabs ([homeTabs],
    // TAB_KEYS_JS on Home), in order (one whose page the script doesn't know is left out, so a tab
    // Facebook adds or renames fails here), right under the screen's top bar, its list below it.
    private fun assertHomesTabBarCopied(where: String, homeTabs: String) {
        val copy = TAB_BAR_COPY_JS
        assertTrue({ "no tab bar on $where (tab_bar_copy.js; Home's tabs: $homeTabs) (${pageShape()})" }, app.waitFor(10_000) {
            eval("!!$copy") == "true"
        })
        assertEquals("the tab bar on $where isn't Home's", homeTabs, eval(
            "[].map.call($copy.querySelectorAll('[data-astryx-tab]'), function (a) { return a.getAttribute('data-astryx-tab'); }).join(' ')"
        ))
        assertEquals("the tab bar isn't right under $where's top bar, with its list below it (${pageShape()})", "true", eval(
            // Right under: the pixel above it is the top bar's (or its box's, the Page's with a 2 px border).
            "(function (bar, top, list) { var above = top && document.elementFromPoint(bar.left + 5, bar.top - 1);" +
                " return !!above && !!list && (top.contains(above) || above.contains(top)) &&" +
                " list.getBoundingClientRect().top + parseFloat(getComputedStyle(list).paddingTop) >= bar.bottom - 1; })(" +
                "$copy.getBoundingClientRect(), window.__astryxPageTopBar(), document.querySelector('[data-astryx-tab-pad]'))"
        ))
    }

    @Test
    fun aPageOpenedAsALink_showsInTheApp() {
        // Facebook answers full loads of some pages with a redirect to its app (intent://); the app
        // opens the web fallback (intentFallbackUrl). A public Page opened as a link must show here,
        // not "Not supported" or nothing.
        openPublicPage()
        if (loadedFromIntentFallback()) note("Facebook sent the public Page's load to its app (intent://): its web fallback opened")
    }

    @Test
    fun aPagesNewestPost_opensFromItsTime() {
        // open_new_post.js opens a post just published from the composer (a memory shared from the
        // Memories page) through the user's profile: the newest post's time there, which opens the
        // post. Checked on a public Page's posts, laid out the same; the composer's snackbar after
        // posting can't be checked live (the checks never post).
        openPublicPage()
        assertTrue({ "open_new_post.js finds no post's time on the Page (a time between left-to-right marks, then the " +
            "audience icon, in a data-action-id) (${pageShape()})" }, app.waitFor(30_000) {
            eval("!!(window.__astryxNewestPostTime && window.__astryxNewestPostTime())") == "true"
        })
        eval("window.__astryxNewestPostTime().click(); 1")
        assertTrue({ "the newest post's time didn't open the post (${app.url(app.mainWebView()).substringBefore('?')})" },
            app.waitFor(20_000) { eval("/^\\/(story\\.php|permalink\\.php|[^/]+\\/posts\\/)/.test(location.pathname)") == "true" })
    }

    @Test
    fun aLinkInAPost_opensItsSiteOutsideTheApp() {
        // A web link in a post: Facebook navigates the page to the site (with an fbclid; through
        // l.facebook.com/l.php before, which fbRedirectSanitizer unwraps), the request interceptor
        // hands it to the browser. The browser's launch is caught here instead of opening it.
        openPublicPage()
        val main = app.mainWebView()
        val launched = AtomicReference<Intent>()
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                val host = intent.data?.host.orEmpty()
                if (intent.action != Intent.ACTION_VIEW || !host.contains('.') || "facebook" in host) return null
                launched.set(intent)
                return Instrumentation.ActivityResult(0, null)
            }
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.addMonitor(monitor)
        try {
            // The Page's latest posts change: down a few screens for one with a web link in its text.
            var tapped = false
            for (screen in 0..6) {
                if (app.tapOn(main, POST_WEB_LINK_JS)) { tapped = true; break }
                scrollDown()
            }
            if (!tapped) {
                gap("post-web-link", "no web link in the public Page's latest posts: links in posts weren't checked")
                return
            }
            assertTrue({ "a web link in a post didn't open its site outside the app (the main view is at " +
                "${app.url(main).substringBefore('?')})" }, app.waitFor(15_000) { launched.get() != null })
            val url = launched.get().dataString.orEmpty()
            assertTrue("a post's link opened as a Facebook redirect instead of its site: ${url.substringBefore('?')}",
                "facebook.com" !in Uri.parse(url).host.orEmpty())
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test
    fun pinchToZoomOff_keepsTheFeedUnzoomed_butPhotosStillZoom() {
        // pinch_to_zoom.js (Pinch to zoom off, the default) rewrites the viewport <meta> so pages
        // don't zoom; photo pages are left zoomable. Facebook adds a second, zoomable viewport
        // <meta> of its own (seen 2026-10-30), so a real pinch is what's checked.
        openFeed()
        val main = app.mainWebView()
        val metas = "[].map.call(document.querySelectorAll('meta[name=viewport]'), function (m) { return m.content; }).join(' || ')"
        app.pinch(app.screenBox(main), 2.5f)
        Thread.sleep(1500)
        val feedScale = eval("visualViewport.scale").toDoubleOrNull() ?: 0.0
        assertTrue("a pinch zoomed the feed to ${"%.2f".format(feedScale)}x with Pinch to zoom off (pinch_to_zoom.js; " +
            "viewport metas: ${eval(metas)})", feedScale < 1.05)
        openPublicPhoto(fromFeed = false)
        Thread.sleep(2000)
        app.pinch(app.screenBox(main), 2.5f)
        assertTrue({ "a pinch no longer zooms a photo page (pinch_to_zoom.js leaves photo.php zoomable; viewport metas: " +
            "${eval(metas)})" }, app.waitFor(5_000) { (eval("visualViewport.scale").toDoubleOrNull() ?: 0.0) > 1.3 })
    }

    @Test
    fun aReelsDownloadButton_savesTheWholeVideoToDownloads() {
        // download_content.js hands the reel's address on Facebook's media servers to the app, which
        // fetches it and writes it to Downloads as it arrives (DownloadBridge.downloadUrl): the
        // server's answer (a video, from a media server, over https) and the app's log of the saved
        // size say it worked. The file is removed after.
        assumeTrue("Downloads are MediaStore's from Android 10", Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
        openPlayingReel()
        val since = System.currentTimeMillis() / 1000 - 1
        val saves = logLines("Astryxbook").count { it.startsWith("Download saved:") }
        val button = shownJs("#materialbook-global-downloader") + "[0]"
        assertTrue({ "no Download button on a playing reel (${pageShape()})" }, app.waitFor(20_000) { eval("!!($button)") == "true" })
        eval("($button).click(); 1")
        try {
            assertTrue({ "the reel's video never reached Downloads (${logLines("Astryxbook").filter { "Download" in it }.takeLast(3)})" },
                app.waitFor(90_000) { logLines("Astryxbook").count { it.startsWith("Download saved:") } > saves })
            val line = logLines("Astryxbook").last { it.startsWith("Download saved:") }
            assertTrue("not a video: $line", line.contains("(video/"))
            val bytes = Regex("""(\d+) bytes""").find(line)!!.groupValues[1].toLong()
            assertTrue("a whole reel is more than ${bytes} bytes ($line)", bytes > 100_000)
        } finally {
            app.deleteDownloads(app.savedDownloads(since, "mp4"))
        }
    }

    @Test
    fun aPhotoPage_showsTheDownloadAndCopyButtons() {
        // download_content.js and copy_to_clipboard.js (both on by default) each put a button over
        // the photo a page shows, found by its viewer's markup or the largest fbcdn picture
        // (media_viewer.js, which they share).
        openPublicPhoto()
        for ((label, script) in listOf("Download content" to "download_content.js", "Copy image to clipboard" to "copy_to_clipboard.js")) {
            assertTrue({ "$script shows no \"$label\" button on a photo page (${pageShape()})" }, app.waitFor(20_000) {
                eval("${shownJs("[aria-label=\"$label\"]")}.length > 0") == "true"
            })
        }
    }

    @Test
    fun homesPhotoButton_asksWhereThePhotoComesFrom() {
        // Facebook's Photo button asks the app for a file (a hidden file input's click), and where the
        // request takes what a camera makes (captureKinds: Home's takes photos), the app asks first:
        // Android's picker or the camera. Dismissed here: nothing is picked, no draft is left.
        openFeed()
        val photo = shownJs("[role=\"button\"][aria-label=\"Photo\"]") + "[0]"
        assertTrue({ "no Photo button on Home (${pageShape()})" }, app.waitFor(20_000) { eval("!!($photo)") == "true" })
        val takePhoto = app.context.getString(R.string.attach_take_photo)
        fun tapAsks(): Boolean {
            app.tapOn(app.mainWebView(), photo, scroll = false)
            return app.waitFor(8_000) { app.textShown(takePhoto) }
        }
        // Tapped once more when Facebook reloads Home a moment after the app starts.
        var asked = tapAsks()
        if (!asked) {
            asked = tapAsks()
            if (asked) note("Home's Photo button asked for a file only on the second tap")
        }
        assertTrue({ "Home's Photo button didn't ask where the photo comes from: its request no longer takes a camera's " +
            "photo, or it opens no file request (captureKinds, FileRequestEffects; ${pageShape()})" }, asked)
        assertTrue(app.tapText(app.context.getString(R.string.cancel)))
        assertTrue("the choice stayed up after Cancel", app.waitFor { !app.textShown(takePhoto) })
    }

    @Test
    fun desktopLayout_showsTheDesktopFeed_andOffAgainTheMobileOne() {
        // Desktop layout loads www.facebook.com in the main view; scripts.js tells it apart by
        // html#facebook (isDesktopMode), which the desktop scripts and Back on the feed rely on.
        // Turned off again, the app opens the mobile feed: m.facebook.com's redirect to the
        // desktop site, which the WebView caches, took the mobile view there (mobileSiteUrl).
        val settings = SettingsDataStore(app.context)
        runBlocking { settings.setDesktopLayout(true) }
        try {
            startApp()
            assertTrue({ "Desktop layout never showed Facebook's desktop feed (html#facebook, a role=main or role=feed) " +
                "(${pageShape()})" }, app.waitFor(60_000) {
                eval("window.isDesktopMode && window.isDesktopMode() && window.isFeed() && " +
                    "!!document.querySelector('[role=\"main\"], [role=\"feed\"]')") == "true"
            })
        } finally {
            runBlocking { settings.setDesktopLayout(false) }
            app.finish()
        }
        startApp()
        assertTrue({ "with Desktop layout off again the app didn't open the mobile feed (${app.url(app.mainWebView()).substringBefore('?')})" },
            app.waitFor(45_000) { eval("location.hostname") == "\"m.facebook.com\"" && eval(FEED_SHOWN_JS) == "true" })
    }

    companion object {
        // The public test group the test account joined ("Android Developer With Android Studio",
        // 2026-10-15) for group shares. Nothing is ever posted there.
        private const val TEST_GROUP_URL = "https://m.facebook.com/groups/355723031242469/"

        // Photos shared at once to Feed and to a group: the feed's composer takes them together, a
        // group's first one alone and the others one by one (share_media.js addOneByOne).
        private const val SHARED_PHOTOS = 3

        // On the clipboard before a long press that shouldn't copy anything.
        private const val CLIP_MARK = "astryx canary clipboard mark"

        // A public post of NASA's with three photos, and its second photo (tiles count from 0).
        private const val PUBLIC_POST = "1658876782274358"
        private const val PUBLIC_POST_PHOTO = "1658876718941031"
        private const val PUBLIC_POST_PHOTO_INDEX = 1

        // The zoom the Page zoom check uses (Settings' 130%).
        private const val PAGE_ZOOM = "130"

        // The page's frames, as host and path (no query: the pixel's carries ids).
        private const val FRAMES_JS =
            "Array.prototype.map.call(document.querySelectorAll('iframe'), function (f) {" +
                " var a = document.createElement('a'); a.href = f.src || 'about:blank';" +
                " return a.hostname + a.pathname; }).join(',')"
        private val GOOGLE_ADS_FRAME =
            Regex("doubleclick|googletagmanager|googlesyndication|googleadservices|google\\.[a-z.]+/(?:pagead|ads)")

        // The reel page's Open app buttons, found by their label ("Open app"; the test account uses
        // Facebook in English) independently of scripts.js's icon: "shown|hidden|shape" (the last
        // shown one's shape: its spans' tag and class chain, no text).
        private const val OPEN_APP_JS = """
            (function () {
              var shown = 0, hidden = 0, shape = '';
              var buttons = document.querySelectorAll('div[role="button"]');
              for (var i = 0; i < buttons.length; i++) {
                var b = buttons[i];
                var t = (b.textContent || '').replace(/[\uD800-\uDBFF][\uDC00-\uDFFF]|[\uE000-\uF8FF]/g, '')
                  .replace(/\s+/g, ' ').trim().toLowerCase();
                if (t !== 'open app') continue;
                var r = b.getBoundingClientRect();
                if (b.style.display === 'none' || !r.width || !r.height) { hidden++; continue; }
                shown++;
                var spans = b.querySelectorAll('span'), chain = [];
                for (var s = 0; s < spans.length && chain.length < 3; s++) {
                  var p = spans[s].parentElement;
                  chain.push((p ? p.tagName.toLowerCase() + '.' + String(p.className).trim().replace(/\s+/g, '.') + ' > ' : '') +
                    'span.' + String(spans[s].className).trim().replace(/\s+/g, '.'));
                }
                shape = chain.join(', ');
              }
              return [shown, hidden, shape].join('|');
            })()
        """

        // The feed's text blocks (div.native-text), the white-space: pre ones, those holding line
        // breaks and those inside a box with a fixed inline px height (up to 6 levels up):
        // "blocks|pre|broken|sized".
        private const val TEXT_LAYOUT_JS = """
            (function () {
              var blocks = document.querySelectorAll('div.native-text'), pre = 0, broken = 0, sized = 0;
              for (var i = 0; i < blocks.length; i++) {
                var b = blocks[i];
                if (getComputedStyle(b).whiteSpace === 'pre') {
                  pre++;
                  if (/\n/.test(b.textContent || '')) broken++;
                }
                for (var e = b, n = 0; e && n < 6; e = e.parentElement, n++) {
                  if (/px$/.test(e.style.height)) { sized++; break; }
                }
              }
              return [blocks.length, pre, broken, sized].join('|');
            })()
        """

        // The window's width, the page's (layout) width and scale, the width the page is laid out
        // to and the widths in the vpd cookies ("v1;<height>x<width>x<density>"; a host-only one
        // PiP left can sit beside the .facebook.com one): "outer|inner|scale|scrollWidth|w1,w2".
        private const val ZOOM_STATE_JS = """
            (function () {
              var widths = document.cookie.split('; ').filter(function (c) { return c.indexOf('vpd=') === 0; })
                .map(function (c) { var m = decodeURIComponent(c.slice(4)).match(/^v1;(\d+)x(\d+)x/); return m ? m[2] : '?'; });
              return [window.outerWidth, window.innerWidth, window.visualViewport.scale,
                document.documentElement.scrollWidth, widths.join(',')].join('|');
            })()
        """

        // The "better on the app" sheet, if one shows: "" or its shape (no text).
        private const val APP_SHEET_JS = """
            (function () {
              var all = document.querySelectorAll('h1, div, span');
              for (var i = 0; i < all.length; i++) {
                var e = all[i];
                if (e.children.length > 2) continue;
                if ((e.textContent || '').replace(/\s+/g, ' ').trim() !== 'Facebook is better on the app') continue;
                var r = e.getBoundingClientRect();
                if (!r.width || !r.height) continue;
                var sheet = document.querySelector('.dialog-screen .bottom.fixed-container');
                return 'title=' + e.tagName.toLowerCase() + ' sheet=' + !!sheet +
                  (sheet ? ' buttons=' + sheet.querySelectorAll('[role="button"]').length + ' h1s=' +
                    sheet.querySelectorAll('h1').length + ' imgs=' + sheet.querySelectorAll('img').length : '');
              }
              return '';
            })()
        """

        // The story editor as story_layout.js tags it: "ok ..." once it has the preview (as wide as
        // the screen), the tools sidebar with two or more tools and the Discard / Share row, else
        // what it has.
        // story_music.js's view of the creator: its panel, rows, a chosen song, the songs it read.
        private const val STORY_MUSIC_STATE_JS = "JSON.stringify(window.__astryxStoryMusic && window.__astryxStoryMusic.state())"

        private const val STORY_LAYOUT_JS = """
            (function () {
              function count(v) { return document.querySelectorAll('[data-astryx-story="' + v + '"]').length; }
              var main = document.querySelector('[data-astryx-story="main"]');
              var r = main ? main.getBoundingClientRect() : null;
              var shape = 'main=' + count('main') + ' tools=' + count('tools') + ' tool=' + count('tool') +
                ' actions=' + count('actions') + ' mainWidth=' + (r ? Math.round(r.width) : 0) + '/' + window.innerWidth +
                ' error=' + !!window.__astryxStoryLayoutError;
              var ok = count('main') === 1 && count('tools') === 1 && count('tool') >= 2 && count('actions') === 1 &&
                !window.__astryxStoryLayoutError && r && r.width >= window.innerWidth * 0.9;
              return (ok ? 'ok ' : '') + shape;
            })()
        """

        // A public Page (NASA's), opened as a link from outside the feed.
        private const val PUBLIC_PAGE_URL = "https://m.facebook.com/NASA/"
        // The text of the test account's kept post for Edit photos (one photo, audience Only me).
        private const val EDIT_PHOTOS_POST = "Astryxbook Edit photos check post, kept, only me"
        // That post's text on the page (the box holding it).
        private val KEPT_POST_TEXT_JS = "[].filter.call(document.querySelectorAll('div, span'), function (n) { return n.children.length === 0 &&" +
            " (n.textContent || '').indexOf(${JSONObject.quote(EDIT_PHOTOS_POST)}) >= 0; })[0]"
        // The public NASA post's second photo, on its own page.
        // A photo page with its photo drawn.
        private const val PHOTO_PAGE_SHOWN_JS = "location.pathname === '/photo.php' && !!document.querySelector('img[src*=\"fbcdn\"]')"
        private const val PUBLIC_PHOTO_URL = "https://m.facebook.com/photo.php?fbid=$PUBLIC_POST_PHOTO"
        // A web link written in a post's text (its own tappable box holding just the address), for
        // tapOn; undefined while there's none.
        private val POST_WEB_LINK_JS = "${shownJs("[data-action-id]")}.filter(function (e) {" +
            " var t = (e.innerText || '').trim(); return /^https?:\\/\\/[^\\s]+$/.test(t) && !/facebook\\.com/.test(t)" +
            " && e.getBoundingClientRect().top > 0 && e.getBoundingClientRect().bottom < innerHeight; })[0]"

        // The feed's extras as the user sees them (the test account uses Facebook in English), each
        // counted once, as shown or hidden when first seen (the Hide scripts act as boxes arrive):
        // "storyTrayShown|suggested shown,hidden|pymk shown,hidden|reels shown,hidden|shape".
        private const val FEED_EXTRAS_JS = """
            (function () {
              var s = window.__canaryExtras || (window.__canaryExtras = { sug: [0, 0], pymk: [0, 0], reels: [0, 0] });
              function shown(e) { var r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; }
              // Shown while any row of its post is (scripts.js feedPostRows): a post hidden only in
              // part, e.g. its header row alone, still shows.
              function count(kind, e) {
                if (e.__canarySeen) return;
                e.__canarySeen = true;
                var rows = window.feedPostRows(e);
                s[kind][(rows.length ? rows.some(shown) : shown(e)) ? 0 : 1]++;
              }
              var texts = document.querySelectorAll('.native-text');
              for (var i = 0; i < texts.length; i++) {
                var t = (texts[i].textContent || '').replace(/\s+/g, ' ').trim();
                if (t === 'Follow' || t === 'Join') count('sug', texts[i]);
                else if (/^people you may know$/i.test(t)) count('pymk', texts[i]);
                else if (/^reels( and short videos)?$/i.test(t)) count('reels', texts[i]);
              }
              var story = [].some.call(document.querySelectorAll('a[href*="/stories/create"], [aria-label^="Create story" i]'), shown);
              var shape = 'tray=' + document.querySelectorAll('[data-mcomponent="MContainer"][data-srat="43"]').length +
                ' hscrollers=' + document.querySelectorAll('.hscroller').length +
                ' boxes=' + document.querySelectorAll('[data-tracking-duration-id]').length + ' scrollY=' + Math.round(scrollY);
              return [story ? 1 : 0, s.sug.join(','), s.pymk.join(','), s.reels.join(','), shape].join('|');
            })()
        """

        // The page's tabs, for a failure: each one's selected state and its first character's code
        // point (Home's is an icon-font glyph), then how many buttons hold the Home button's icon.
        private const val TABS_SHAPE_JS =
            "[].map.call(document.querySelectorAll('[role=tab]'), function (t) { return t.getAttribute('aria-selected') + ':' +" +
                " ((t.textContent || '').trim().codePointAt(0) || 0).toString(16); }).join(' ') + ' homeButtonIcons=' +" +
                " [].filter.call(document.querySelectorAll('[role=button] span'), function (s) { return s.textContent === '\\uDB86\\uDD46'; }).length"

        // "posts|loaderBelow|prefetched|prefetchedBelow" (FeedLoading): the feed list's posts (its
        // rows' distinct data-tracking-duration-id), its last loading row's distance below the window
        // ("" without one) and feed_prefetch.js's record (window.__astryxFeedPrefetched).
        private const val FEED_LOADING_JS = """
            (function () {
              var list = document.querySelector('[data-type="vscroller"]');
              var rows = list ? list.children : [];
              var ids = {}, posts = 0, loader = null;
              for (var i = 0; i < rows.length; i++) {
                var id = rows[i].getAttribute('data-tracking-duration-id');
                if (id && !ids[id]) { ids[id] = true; posts++; }
                if (rows[i].hasAttribute('data-on-first-visibility-action-id')) loader = rows[i];
              }
              var p = window.__astryxFeedPrefetched || { count: 0, farthest: '' };
              return [posts, loader ? Math.round(loader.getBoundingClientRect().top - innerHeight) : '', p.count, p.farthest].join('|');
            })()
        """

        // Facebook's tab bar: "on <top>,<bottom>" while it's inside the window, "off ..." when it's
        // scrolled away, "none" without one.
        // Facebook's tabs by their keys (the first word of each one's aria-label, as tab_bar_copy.js
        // reads it), in order.
        private const val TAB_BAR_COPY_JS = "document.getElementById('astryx-tab-bar-copy')"
        private const val TAB_KEYS_JS =
            "[].map.call(document.querySelectorAll('[role=tab][aria-label]'), function (t) {" +
                " return t.getAttribute('aria-label').split(',')[0].toLowerCase().replace(/[^a-z_]/g, ''); }).join(' ')"

        private const val TAB_BAR_JS = """
            (function () {
              var bar = document.querySelector('[role="tablist"]');
              if (!bar) return 'none';
              var r = bar.getBoundingClientRect();
              var on = r.height > 0 && r.top >= -1 && r.bottom <= innerHeight + 1;
              return (on ? 'on ' : 'off ') + Math.round(r.top) + ',' + Math.round(r.bottom);
            })()
        """

        // The prefixes facebook-canary.yml looks for; the status code is one the runner doesn't use.
        private const val NOTE_PREFIX = "CANARY NOTE: "
        private const val GAP_PREFIX = "CANARY GAP: "
        private const val UNTESTABLE_PREFIX = "CANARY UNTESTABLE: "
        private const val NOTE_STATUS = 3
        // A public reel posted as a video in a post ("A Day With My Cat"), as the story address its
        // share link came back as: story_fbid is the reel's id, share_url a reel share link (a
        // made-up one: a real one names whoever shared it; only its shape counts).
        private const val STORY_REEL_ID = "1427052772729171"
        // A wide (16:9) public video of NASA's, which the mobile site plays at /reel/<id> too.
        private const val WIDE_VIDEO_ID = "1921157935521831"
        private const val STORY_OF_A_REEL = "https://m.facebook.com/story.php?story_fbid=$STORY_REEL_ID&id=61594936681030" +
            "&share_url=https%3A%2F%2Fwww.facebook.com%2Fshare%2Fr%2FAstryxCanary%2F"
        // Fetches Facebook's stories page as the creator would move to it: "<status> <path>" once
        // redirects are followed, in window.__astryxStoriesPage.
        private const val STORIES_PAGE_FETCH_JS =
            "fetch('/stories', { credentials: 'include' }).then(function (r) {" +
                " window.__astryxStoriesPage = r.status + ' ' + new URL(r.url).pathname.replace(/\\/$/, ''); })" +
                ".catch(function (e) { window.__astryxStoriesPage = 'error ' + e; }); 1"
        // A visible link to the story creator on the stories page (Add to story, or Create a story).
        // A feed post's Share button and its sheet's Send as a message, found by their icons (the
        // icon font's U+F037A share arrow and U+F3031 Messenger logo, read on the emulator 2026-10-27):
        // [glyph]'s [index]th item, for tapOn; undefined while there's none.
        private fun iconActionJs(glyph: String, index: Int = 0) =
            "${shownJs("[data-action-id]")}.filter(function (e) {" +
                " return (e.innerText || '').trim().indexOf('$glyph') === 0; })[$index]"
        // The Share sheet's items on screen (their labels), for failures; "" without a sheet.
        private const val SHEET_ITEMS_JS =
            "[].filter.call(document.querySelectorAll('[data-action-id][aria-label]'), function (e) {" +
                " var r = e.getBoundingClientRect(); return r.width > 200 && r.height > 30 && r.height < 80 && r.top > innerHeight / 3; })" +
                ".map(function (e) { return e.getAttribute('aria-label'); }).join(', ')"
        // The feed drawn (m.facebook.com's components on the page).
        // A page's own start time: another page's differs.
        private const val DOCUMENT_JS = "performance.timeOrigin"
        private const val FEED_SHOWN_JS = "document.querySelectorAll('[data-mcomponent]').length > 0"
        private const val SHARE_ICON = "\\uDB80\\uDF7A"
        private const val MESSENGER_ICON = "\\uDB8C\\uDC31"
        // Records the page's window.open (m.facebook.com's Send as a message opens Messenger's share link with it).
        private const val RECORD_WINDOW_OPEN_JS =
            "(function () { if (window.__canaryOpenHook) return 1; window.__canaryOpenHook = true; var o = window.open;" +
                " window.open = function (u) { window.__canaryOpened = String(u); return o.apply(this, arguments); }; return 1; })()"
        // The elements matching [selector] that have a size, in page order (a JS array).
        private fun shownJs(selector: String) =
            "[].filter.call(document.querySelectorAll(${JSONObject.quote(selector)}), function (e) {" +
                " var r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0; })"
        // The open chat's message box (Messenger's Lexical editor), for tapOn and the checks that read
        // it; undefined on the chat list, which keeps a box with no size.
        private val MESSAGE_BOX_FIND_JS = shownJs("[role=textbox][contenteditable=true]") + "[0]"
        // The message box's emoji button, and whether its picker (a dialog with a search box) is
        // "shown" wholly on the screen, "none", or off it.
        private val CHAT_EMOJI_BUTTON_JS = shownJs("[role=button][aria-label=\"Choose an emoji\"]") + ".pop()"
        private const val EMOJI_PICKER_JS = "(function () { var i = document.querySelector('[role=dialog] input');" +
            " if (!i) return 'none'; var r = i.closest('[role=dialog]').getBoundingClientRect();" +
            " return r.top >= 0 && r.bottom <= innerHeight ? 'shown' : 'off the screen: ' + Math.round(r.top) + ' to ' + Math.round(r.bottom); })()"
        // What aChatsUnsentMessage_isKeptOverBackAndReturn types (one word: input text).
        private const val DRAFT = "astryxdraftcheck"
        private val MESSAGE_BOX_TEXT_JS = "(function () { var e = $MESSAGE_BOX_FIND_JS; return e ? e.innerText : ''; })()"
        // The comment button of the reel on screen (the test account's Facebook is in English).
        private val REEL_COMMENT_BUTTON_JS = shownJs("[role=button][aria-label^=\"Comment on reel\"]") +
            ".filter(function (b) { var r = b.getBoundingClientRect(); return r.top >= 0 && r.bottom <= innerHeight; })[0]"
        // The page's (first) video playing, with something to play.
        private const val PLAYING_JS =
            "(function (v) { return !!v && !v.paused && v.readyState >= 2; })(document.querySelector('video'))"
        // Where reel_comments_audio.js's sound is (s), -1 while none plays.
        private const val REEL_COMMENTS_SOUND_JS = "window.__astryxReelCommentsAudio.position()"
        // The comments' sound playing while the reel on the page plays heard (not muted, not
        // silenced through reel_comments_audio.js's gain). Playing with something to play: on Back
        // Facebook empties the reel's <video> without pausing it (nothing loaded, nothing heard), and
        // the script silences it on the 'play' right after (2026-11-11).
        private const val REEL_HEARD_WITH_SOUND_JS = "$REEL_COMMENTS_SOUND_JS >= 0 && $PLAYING_JS && (function (v) { return " +
            "!v.muted && !(v.__astryxSilencer && v.__astryxSilencer.gain.value === 0); })(document.querySelector('video'))"
        private const val ADD_TO_STORY_SHOWN_JS =
            "[].some.call(document.querySelectorAll('a[href*=\"/stories/create\"]'), function (a) {" +
                " return a.getBoundingClientRect().width > 0; })"
        // What the stories page shows, for failures: address, headings, creator links and their boxes.
        private const val STORIES_SHAPE_JS =
            "location.pathname + ' | ' + [].map.call(document.querySelectorAll('h1, h2, h3'), function (h) {" +
                " return h.innerText.slice(0, 30); }).join(', ') + ' | ' +" +
                " [].map.call(document.querySelectorAll('a[href*=\"/stories/create\"]'), function (a) {" +
                " var r = a.getBoundingClientRect(); return Math.round(r.width) + 'x' + Math.round(r.height); }).join(', ')"
        // The widths in the page's vpd cookies ("v1;<height>x<width>x<density>").
        private const val VPD_WIDTHS_JS =
            "document.cookie.split('; ').filter(function (c) { return c.indexOf('vpd=') === 0; })" +
                ".map(function (c) { var m = decodeURIComponent(c.slice(4)).match(/^v1;\\d+x(\\d+)x/); return m ? m[1] : '?'; }).join(',')"
        // No vpd cookie narrower than 60% of the window (a PiP window's).
        private const val NO_NARROW_VPD_JS =
            "(function () { var w = $VPD_WIDTHS_JS.split(','); return w.every(function (x) {" +
                " return !x || x === '?' || Number(x) >= window.outerWidth * 0.6; }); })()"
        // A public reel (shared with Public), for when the Reels tab has nothing for the account.
        // How long the Reels tab's reel must stay before a check counts on it (openPlayingReel).
        private const val REELS_TAB_SETTLE_MS = 4000L
        private const val PUBLIC_REEL_URL = "https://m.facebook.com/reel/1360854416127071/"
        // The page's shape, for a failure message in the public issue (no page text and nothing of
        // the account's: the address without values, the title, counts, and the ids of Facebook's
        // own static icons, which open_feeds.js and scripts.js look for).
        private const val PAGE_SHAPE_JS =
            "(function () { var icons = Array.prototype.slice.call(document.querySelectorAll('img[src*=\"rsrc.php\"]'))" +
                ".map(function (i) { var m = (i.getAttribute('src') || '').match(/([A-Za-z0-9_-]{8,})\\.(png|gif|webp)/); return m ? m[1] : null; })" +
                ".filter(function (x) { return x; }).slice(0, 15);" +
                " return location.pathname + location.search.replace(/=[^&]*/g, '=') + ' title=' + document.title +" +
                " ' buttons=' + document.querySelectorAll('[role=button]').length + ' videos=' + document.querySelectorAll('video').length +" +
                " ' login=' + !!document.querySelector('input[name=pass]') +" +
                " ' feedsIcon=' + !!document.querySelector('img[src*=FTDJiLwLrcM]') + ' feedsLabel=' + !!document.querySelector('[aria-label=Feeds]') +" +
                " ' icons=' + icons.join(','); })()"
        // How far down the feed, and through how many reels, the Remove ads checks look for an ad.
        private const val FEED_SCREENS = 15
        private const val REELS_TO_SEE = 15

        // An ad label found by its text alone ("Sponsored", "Ad"; the test account uses Facebook in
        // English), independently of how adblock.js finds it: an element showing just the label,
        // once icon glyphs, direction marks, spaces and separators are left out. Its shape, for a
        // failure message: tag, class, colour and its parent's tag and class, no text.
        private const val AD_LABEL_FNS = """
            function canaryText(e) {
              return (e.textContent || '').replace(/[\uE000-\uF8FF\u200B-\u200F\u202A-\u202E\u2060-\u2069\uFEFF]/g, '')
                .replace(/[\s\u00B7\u2022|:-]+/g, ' ').trim().toLowerCase();
            }
            function canaryLabelIn(root, words) {
              var all = root.querySelectorAll('*');
              for (var i = 0; i < all.length; i++) {
                var e = all[i];
                if (e.children.length > 2 || !e.getClientRects().length) continue;
                var t = canaryText(e);
                if (words.indexOf(t) < 0) continue;
                // The innermost element showing it.
                for (var deeper = true; deeper;) {
                  deeper = false;
                  for (var c = e.firstElementChild; c; c = c.nextElementSibling) {
                    if (canaryText(c) === t) { e = c; deeper = true; break; }
                  }
                }
                return e;
              }
              return null;
            }
            function canaryShape(e) {
              var p = e.parentElement;
              return e.tagName.toLowerCase() + '.' + String(e.className || '').trim().replace(/\s+/g, '.') +
                ' color=' + (e.style.color || getComputedStyle(e).color) + ' in ' +
                (p ? p.tagName.toLowerCase() + '.' + String(p.className || '').trim().replace(/\s+/g, '.') : 'none');
            }
        """

        // The feed's posts as adblock.js sees them (scripts.js feedPostRows, counted by their first
        // row) and the ones it hid (every row hidden, with the grey label it looks for inside), and
        // the Sponsored labels still showing anywhere on the feed (leaf elements; found by their
        // text, not as adblock.js finds them), counted across scrolls: "posts|hidden|missed|shape". A
        // missed label's shape names the Facebook boxes around it (data-mcomponent, #data-dcm-id),
        // for fixing adblock.js.
        private const val FEED_ADS_JS = """
            (function () {
              $AD_LABEL_FNS
              var grey = 'div.native-text.rslh > span.f5[style*="color:#8a8d91"]';
              var s = window.__canaryFeed || (window.__canaryFeed = { posts: 0, hidden: 0, missed: 0, shape: '' });
              var all = document.querySelectorAll('[data-type="vscroller"] > [data-tracking-duration-id]');
              for (var i = 0; i < all.length; i++) {
                var post = window.feedPostRows(all[i]);
                var p = post[0];
                if (p !== all[i]) continue;
                if (!p.__canarySeen) { p.__canarySeen = true; s.posts++; }
                if (!p.__canaryHidden && post.every(function (r) { return r.style.display === 'none'; }) &&
                    post.some(function (r) { return r.querySelector(grey); })) { p.__canaryHidden = true; s.hidden++; }
              }
              var els = document.body.querySelectorAll('*');
              for (var j = 0; j < els.length; j++) {
                var e = els[j];
                if (e.children.length || e.__canaryLabel || canaryText(e) !== 'sponsored' || !e.getClientRects().length) continue;
                e.__canaryLabel = true;
                s.missed++;
                var chain = [];
                for (var a = e.parentElement, n = 0; a && n < 15; a = a.parentElement, n++) {
                  var m = a.getAttribute('data-mcomponent');
                  if (m) chain.push(m + (a.hasAttribute('data-dcm-id') ? '#' + a.getAttribute('data-dcm-id') : ''));
                }
                s.shape = canaryShape(e) + ' boxes=' + (chain.join('<') || 'none');
              }
              return [s.posts, s.hidden, s.missed, s.shape].join('|');
            })()
        """

        // The feed's structure, for a failure message (no text): how many of Facebook's boxes there
        // are, the commonest data-dcm-id values of its MContainers, the feed lists and their tracked
        // rows (feedPostRows), the text blocks and grey spans adblock.js looks at, and how far the
        // page scrolled.
        private const val FEED_SHAPE_JS = """
            (function () {
              var ids = {};
              var boxes = document.querySelectorAll('[data-mcomponent="MContainer"]');
              for (var i = 0; i < boxes.length; i++) {
                var id = boxes[i].getAttribute('data-dcm-id') || 'none';
                ids[id] = (ids[id] || 0) + 1;
              }
              var top = Object.keys(ids).sort(function (a, b) { return ids[b] - ids[a]; }).slice(0, 5)
                .map(function (k) { return k + ':' + ids[k]; }).join(',');
              return 'components=' + document.querySelectorAll('[data-mcomponent]').length +
                ' containers=' + boxes.length + ' dcmIds=' + (top || 'none') +
                ' lists=' + document.querySelectorAll('[data-type="vscroller"]').length +
                ' trackedRows=' + document.querySelectorAll('[data-type="vscroller"] > [data-tracking-duration-id]').length +
                ' textBlocks=' + document.querySelectorAll('div.native-text.rslh').length +
                ' greySpans=' + document.querySelectorAll('span.f5[style*="color:#8a8d91"]').length +
                ' scrollY=' + Math.round(window.scrollY) + ' height=' + document.documentElement.scrollHeight;
            })()
        """

        // The reels seen (div.vertically-snappable), the ones adblock.js emptied as ads and the ones
        // still showing an ad label, counted as the user moves on: "reels|hidden|missed|shape".
        private const val REEL_ADS_JS = """
            (function () {
              $AD_LABEL_FNS
              var s = window.__canaryReels || (window.__canaryReels = { reels: 0, hidden: 0, missed: 0, shape: '' });
              var all = document.querySelectorAll('div.vertically-snappable');
              for (var i = 0; i < all.length; i++) {
                var r = all[i];
                if (!r.__canarySeen) { r.__canarySeen = true; s.reels++; }
                if (r.dataset.adHidden === 'true') {
                  if (!r.__canaryHidden) { r.__canaryHidden = true; s.hidden++; }
                  continue;
                }
                if (r.__canaryMissed) continue;
                var label = canaryLabelIn(r, ['ad', 'sponsored']);
                if (label) { r.__canaryMissed = true; s.missed++; s.shape = canaryShape(label); }
              }
              return [s.reels, s.hidden, s.missed, s.shape].join('|');
            })()
        """

        // Brings the next reel below the one on screen into view, as a swipe up would; false when
        // there's none (yet).
        private const val NEXT_REEL_JS =
            "(function () { var all = document.querySelectorAll('div.vertically-snappable');" +
                " for (var i = 0; i < all.length; i++) { if (all[i].getBoundingClientRect().top > 10) {" +
                " all[i].scrollIntoView(); return true; } } return false; })()"

        // Starts fetching the playing reel's data-video-url as download_content.js does (only its
        // first bytes are read), the answer in window.__canaryVideoFile: "status=.. type=.. box=..".
        // Returns "fetching", or why it couldn't (no address in the result: it carries a signature).
        private const val VIDEO_FILE_JS = """
            (function () {
              var videos = document.querySelectorAll('video'), v = null;
              for (var i = 0; i < videos.length; i++) { if (!videos[i].paused) { v = videos[i]; break; } }
              v = v || videos[0];
              if (!v) return 'no video';
              var player = v.closest('[data-video-url]');
              if (!player) {
                var chain = [];
                for (var e = v.parentElement; e && chain.length < 8; e = e.parentElement) {
                  if (e.getAttribute('data-mcomponent')) chain.push(e.getAttribute('data-mcomponent'));
                }
                return 'no [data-video-url] around the video (its players: ' + (chain.join(',') || 'none') + ')';
              }
              var url = player.getAttribute('data-video-url') || '';
              if (url.indexOf('https://') !== 0) return 'data-video-url is not https (' + url.slice(0, 6) + ')';
              window.__canaryVideoFile = 'pending';
              fetch(url).then(function (r) {
                var type = r.headers.get('content-type') || '';
                if (!r.body) { window.__canaryVideoFile = 'status=' + r.status + ' type=' + type + ' box=none'; return; }
                var reader = r.body.getReader();
                return reader.read().then(function (c) {
                  reader.cancel();
                  var b = c.value || new Uint8Array(0);
                  var box = String.fromCharCode.apply(null, Array.prototype.slice.call(b.subarray(4, 8)));
                  window.__canaryVideoFile = 'status=' + r.status + ' type=' + type + ' box=' + box +
                    ' player=' + (player.getAttribute('data-mcomponent') || 'none');
                });
              }).catch(function (e) { window.__canaryVideoFile = 'error=' + e.name; });
              return 'fetching';
            })()
        """

        // sessionStorage's note that m.facebook.com sent the device's details (RELAYOUT_PAGE_JS).
        private const val DEVICE_INFO_KEY = "sharedprefs.web.last_device_info"

        // The Messages layer's page, for a failure message (no text, nothing of the account's): the
        // address's shape, and counts of what the chat checks look for.
        private const val LAYER_SHAPE_JS =
            "(function () { var big = Array.prototype.filter.call(document.querySelectorAll('img'), function (i) {" +
                " var r = i.getBoundingClientRect(); return r.width >= 100 && r.height >= 100; }).length;" +
                " return location.pathname.replace(/\\d{3,}/g, 'N') + ' main=' + !!document.querySelector('[role=main]') +" +
                " ' imgs=' + document.querySelectorAll('img').length + ' bigImgs=' + big +" +
                " ' reelLinks=' + document.querySelectorAll('a[href*=\"/reel/\"], a[href*=\"/share/r/\"]').length +" +
                " ' inputs=' + document.querySelectorAll('input').length + ' dialogs=' + document.querySelectorAll('[role=dialog]').length; })()"

        // Opens the chat's largest photo (at least 100 px each way, not a link's picture: a shared reel,
        // post or link preview, which is a link; a link's preview at the chat's end was opened instead
        // while the photo above it was still small, 2026-10-28) as a tap would; false while there's none.
        private const val OPEN_CHAT_PHOTO_JS = """
            (function () {
              var root = document.querySelector('[role="main"]') || document.body;
              var imgs = root.querySelectorAll('img'), best = null, area = 0;
              for (var i = 0; i < imgs.length; i++) {
                var r = imgs[i].getBoundingClientRect();
                if (r.width < 100 || r.height < 100 || imgs[i].closest('a[href]')) continue;
                if (r.width * r.height > area) { area = r.width * r.height; best = imgs[i]; }
              }
              if (!best) return false;
              best.scrollIntoView({ block: 'center' });
              (best.closest('[role="button"], a') || best).click();
              return true;
            })()
        """

        // The photo viewer laid out by layer_photo_viewer.js, on screen.
        private const val PHOTO_VIEWER_OPEN_JS =
            "Array.prototype.some.call(document.querySelectorAll('[data-astryx-photo-row]'), function (e) {" +
                " return e.isConnected && e.getBoundingClientRect().width > 0; })"

        // What layer_photo_viewer.js would have found, for a failure message: the photos shown
        // with object-fit: contain and, for each, the child counts of its ancestors.
        private const val PHOTO_VIEWER_SHAPE_JS = """
            (function () {
              var out = [];
              var imgs = document.querySelectorAll('img');
              for (var i = 0; i < imgs.length && out.length < 3; i++) {
                if (getComputedStyle(imgs[i]).objectFit !== 'contain') continue;
                var counts = [];
                for (var e = imgs[i].parentElement, n = 0; e && n < 8; e = e.parentElement, n++) counts.push(e.children.length);
                out.push(Math.round(imgs[i].getBoundingClientRect().width) + 'px kids=' + counts.join(','));
              }
              return 'contained photos: ' + (out.join('; ') || 'none');
            })()
        """

        // The chat's latest shared reel (a link to a /reel/ page, or Facebook's share link for one),
        // for tapOn; undefined while there's none.
        private val CHAT_REEL_JS = shownJs("a[href*=\"/reel/\"], a[href*=\"/share/r/\"]") + ".pop()"

        // The chat's latest shared post (Facebook's /share/p/ link), for tapOn.
        private val CHAT_POST_JS = shownJs("a[href*=\"/share/p/\"]") + ".pop()"

        // The "From your link" label (the test account's Facebook is in English), found by its
        // text, independently of linked_post.js, in the top third of the screen.
        private const val LINKED_POST_AT_TOP_JS = """
            (function () {
              var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT), n;
              while ((n = w.nextNode())) {
                if (n.nodeValue.trim() !== 'From your link') continue;
                var r = n.parentElement.getBoundingClientRect();
                return r.height > 0 && r.top >= 0 && r.top < window.innerHeight / 3;
              }
              return false;
            })()
        """

        // The chat's shared post on screen.
        private const val CHAT_POST_ON_SCREEN_JS =
            "Array.prototype.some.call(document.querySelectorAll('a[href*=\"/share/p/\"]'), function (a) {" +
                " var r = a.getBoundingClientRect(); return r.height > 0 && r.bottom > 0 && r.top < window.innerHeight; })"

        // A chat on screen: its message box has a size (the chat list keeps it with none).
        private val CHAT_OPEN_JS = "!!($MESSAGE_BOX_FIND_JS)"

        // What follows /messages/ in FB_TEST_CHAT's chat ("t/<id>", "e2ee/t/<id>"), given as its
        // address, that path or a bare id.
        private fun chatPath(chat: String): String {
            val path = chat.substringAfter("/messages/", chat).substringBefore('?').substringBefore('#').trim('/')
            val full = if ('/' in path) path else "t/$path"
            require(Regex("^(e2ee/)?t/[A-Za-z0-9._-]+$").matches(full)) { "FB_TEST_CHAT isn't a chat: $full" }
            return full
        }

        // The chat's row in the chat list, when on screen (a JS array).
        private fun chatRowJs(chat: String) = shownJs("a[href=\"/messages/$chat/\"]")

        // Whether the layer shows the chat list: the chat's row on screen, and no message box.
        private fun chatListShownJs(chat: String) = """
            (function () {
              if ($MESSAGE_BOX_FIND_JS) return false;
              return ${chatRowJs(chat)}.length > 0;
            })()
        """

        // Whether the chat at [chat] (chatPath's) shows in the layer: its message box is on screen.
        // While the chat list shows instead, the chat's row is tapped (at most every 3 s).
        private fun chatShownJs(chat: String) = """
            (function () {
              if ($MESSAGE_BOX_FIND_JS) return true;
              var row = ${chatRowJs(chat)}[0];
              if (row && !(Date.now() - (window.__canaryRowTap || 0) < 3000)) {
                window.__canaryRowTap = Date.now();
                row.click();
              }
              return false;
            })()
        """

        // What the page's videos are doing, for a failure message: a reel that doesn't play on one
        // device only (an emulator without the codec, an error from Facebook's server) shows here.
        private const val VIDEO_STATE_JS =
            "(function () { var v = document.querySelectorAll('video'); if (!v.length) return location.pathname + ': no video';" +
                " return location.pathname + ': ' + Array.prototype.slice.call(v, 0, 3).map(function (e) {" +
                " return 'paused=' + e.paused + ' ready=' + e.readyState + ' net=' + e.networkState +" +
                " ' error=' + (e.error ? e.error.code : 'none') + ' src=' + (e.currentSrc || '').slice(0, 12); }).join('; '); })()"
        // The detector's video played again, unmuted, as a tap would (Facebook may pause it in the
        // background).
        private const val PLAY_DETECTED_JS =
            "(function (v) { if (v) { v.muted = false; var p = v.play(); if (p && p.catch) p.catch(function () {}); } })" +
                "(window.__astryxLastActiveVideo || document.querySelector('video')); 1"
        // The detector's video's playback time while it counts as playing (getActiveVideo in
        // pip_video_detector.js), -1 otherwise.
        private const val DETECTED_PLAYING_TIME_JS =
            "(function (v) { return v && !v.paused && !v.ended && v.readyState > 2 && !v.muted && v.volume > 0" +
                " ? v.currentTime : -1; })(window.__astryxLastActiveVideo)"
    }
}
