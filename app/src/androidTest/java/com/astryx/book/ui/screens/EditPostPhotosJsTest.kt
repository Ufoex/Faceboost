package com.astryx.book.ui.screens
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.astryx.book.PageFixture
import com.eepiemi.materialbook.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * edit_post_photos.js: m.facebook.com's Edit post screen gets an "Edit photos" button on its
 * "Photos/videos" row, which opens the user's profile on the desktop site in the Messages layer
 * (AstryxPage `layerUrl`, caught here). The screen is shaped as read on the user's phone
 * (2026-12-01): an MScreen holding a text box, a heading text block, then a sideways-scrolling box
 * of server images. The new-post composer (/composer/), a screen without a text box and a post's own
 * page (its comment box in a bar fixed at the screen's foot, after the post) get none.
 */
@RunWith(AndroidJUnit4::class)
class EditPostPhotosJsTest {

    private val page = PageFixture(width = 1080, height = 2000)

    private fun open(path: String = "/", html: String = EDIT_SCREEN, strings: String = "") {
        page.load("https://m.facebook.com$path", html)
        page.stubPageCalls()
        if (strings.isNotEmpty()) page.eval("window.__astryxStrings = $strings; 1")
        page.run(R.raw.edit_post_photos)
    }

    private fun button() = page.eval("(function (b) { return b ? b.textContent : ''; })(document.querySelector('[data-astryx-edit-photos]'))")

    // None after the script has had time to add one.
    private fun assertNoButton() {
        Thread.sleep(800)
        assertEquals("\"\"", button())
    }

    @Test
    fun theEditPostScreen_getsEditPhotos_whichOpensTheProfileInTheLayer() {
        open()
        assertTrue("no Edit photos on the Edit post screen", page.waitFor { button() == "\"Edit photos\"" })
        // On the heading's row, at the screen's right edge.
        assertEquals("true", page.eval("(function (b, h) { var r = b.getBoundingClientRect(), t = h.getBoundingClientRect();" +
            " return r.right <= innerWidth && r.right > innerWidth - 40 && r.top < t.bottom && r.bottom > t.top; })" +
            "(document.querySelector('[data-astryx-edit-photos]'), document.getElementById('heading'))"))
        page.eval("document.querySelector('[data-astryx-edit-photos]').click(); 1")
        assertEquals("\"layerUrl https://www.facebook.com/me\"", page.pageCalls("url"))
    }

    // The post's first line goes along after #astryx-edit= (find_edited_post.js finds the post by it).
    @Test
    fun thePostsFirstLine_goesAlongToFindIt() {
        open(html = EDIT_SCREEN.replace("<textarea></textarea>", "<textarea>A walk by the sea\nand more</textarea>"))
        assertTrue(page.waitFor { button() == "\"Edit photos\"" })
        page.eval("document.querySelector('[data-astryx-edit-photos]').click(); 1")
        assertEquals("\"layerUrl https://www.facebook.com/me#astryx-edit=A%20walk%20by%20the%20sea\"", page.pageCalls("url"))
    }

    // A post of one photo: its row doesn't scroll (the emulator's test post, 2026-12-02).
    @Test
    fun aOnePhotoPost_getsEditPhotosToo() {
        open(html = EDIT_SCREEN.replace("overflow-x:auto;", "overflow:hidden;"))
        assertTrue("no Edit photos on a one-photo post's Edit post", page.waitFor { button() == "\"Edit photos\"" })
    }

    @Test
    fun itsWord_comesFromTheApp() {
        open(strings = "{ editPhotos: 'עריכת תמונות' }")
        assertTrue(page.waitFor { button() == "\"עריכת תמונות\"" })
    }

    @Test
    fun theNewPostComposer_getsNone() {
        open(path = "/composer/")
        assertNoButton()
    }

    @Test
    fun aScreenWithoutATextBox_getsNone() {
        open(html = EDIT_SCREEN.replace("<textarea></textarea>", ""))
        assertNoButton()
    }

    // A post's own page ("Your post", 2026-12-06 on the user's phone): its only text box is the
    // comment box, in a bar fixed at the screen's foot, after the post's photos in the page.
    @Test
    fun aPostsOwnPage_withItsCommentBar_getsNone() {
        open(html = withBoxAfterThePhotos("position:fixed;bottom:0;width:100%"))
        assertNoButton()
    }

    // A text box after the photos isn't the post's, wherever it is.
    @Test
    fun aTextBoxAfterThePhotos_isntThePosts() {
        open(html = withBoxAfterThePhotos(""))
        assertNoButton()
    }

    // EDIT_SCREEN with its text box moved after the photos, in a box styled [style].
    private fun withBoxAfterThePhotos(style: String) = EDIT_SCREEN.replace("<textarea></textarea>", "").removeSuffix("</div>") +
        "<div data-mcomponent='MContainer' style='$style'><textarea placeholder='Write a comment'></textarea></div></div>"

    internal companion object {
        /** m.facebook.com's Edit post screen, its photos strip under a heading (shared with EditPhotosTest). */
        const val EDIT_SCREEN = "<div data-mcomponent='MScreen'><div data-mcomponent='MContainer'>" +
            "<textarea></textarea>" +
            "<div data-mcomponent='ServerTextArea' id='heading' style='width:133px;height:24px;margin-left:41px'><span>Photos/videos</span></div>" +
            "<div data-mcomponent='MContainer' style='width:100%;height:110px;overflow-x:auto;white-space:nowrap'>" +
            "<div data-mcomponent='MContainer' style='display:inline-block'><div data-mcomponent='ServerImageArea'>" +
            "<img width='108' height='108'></div></div>" +
            "<div data-mcomponent='MContainer' style='display:inline-block'><div data-mcomponent='ServerImageArea'>" +
            "<img width='108' height='108'></div></div></div></div></div>"
    }
}
