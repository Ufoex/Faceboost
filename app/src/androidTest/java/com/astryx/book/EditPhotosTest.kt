package com.astryx.book
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.astryx.book.ui.screens.EditPostPhotosJsTest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Edit photos on m.facebook.com's Edit post (edit_post_photos.js), with a real finger: on the phone
 * (v1.53) a tap on the button did nothing, as Facebook's screen takes touches itself and the button
 * got no click. Here the test page does what such a screen can: it cancels every touch's end (no
 * click follows) and lays a transparent layer over the row. A real tap must still open the user's
 * profile on the desktop site in the Messages layer.
 */
@RunWith(AndroidJUnit4::class)
class EditPhotosTest {

    private val app = AppHarness()

    @After
    fun tearDown() = app.finish()

    @Test
    fun aRealTapOnEditPhotos_opensTheProfileInTheLayer_thoughTheScreenTakesTheTouch() {
        app.start()
        app.loadPage("https://m.facebook.com/?n=editphotos", "<html><body>" + EditPostPhotosJsTest.EDIT_SCREEN +
            "<div style='position:fixed;left:0;top:0;right:0;bottom:0;z-index:10'></div>" +
            "<script>window.__testPage = true; document.addEventListener('touchend', function (e) { e.preventDefault(); }, true);</script></body></html>")
        val main = app.mainWebView()
        val button = "document.querySelector('[data-astryx-edit-photos]')"
        assertTrue("no Edit photos on the Edit post screen", app.waitFor(15_000) { app.eval("!!$button", main) == "true" })
        assertTrue("the button couldn't be tapped", app.tapOn(main, button, scroll = false))
        assertTrue("a real tap on Edit photos didn't open the profile in the Messages layer", app.waitFor(20_000) {
            app.layerOpen() && app.layerWebView()?.let { app.url(it).startsWith("https://www.facebook.com/") } == true
        })
    }
}
