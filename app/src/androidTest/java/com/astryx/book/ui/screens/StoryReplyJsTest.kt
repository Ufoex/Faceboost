package com.astryx.book.ui.screens
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.astryx.book.PageFixture
import com.eepiemi.materialbook.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * story_reply.js: m.facebook.com answers a tap on a story's "Send message" bar with a sheet, "Reply to
 * Stories on the app", instead of its reply box. The same story is opened on the desktop site in the
 * Messages layer (AstryxPage `layerUrl`, caught here), where it can be replied to, and the sheet is
 * left by Back (counted here). The sheet is shaped as read on a Galaxy A56 (2026-12-01): an MScreen
 * `dialog-screen` with the person's picture, a heading, a line, an Open app button and a close button.
 */
@RunWith(AndroidJUnit4::class)
class StoryReplyJsTest {

    private val page = PageFixture(width = 1080, height = 2000)

    private fun open(path: String = STORY_PATH, html: String = STORY) {
        page.load("https://m.facebook.com$path", html)
        page.stubPageCalls()
        page.eval("window.__backs = 0; history.back = function () { window.__backs++; }; 1")
        page.run(R.raw.story_reply)
    }

    private fun showSheet(sheet: String = SHEET) =
        page.eval("var d = document.createElement('div'); d.innerHTML = ${org.json.JSONObject.quote(sheet)};" +
            " document.body.appendChild(d.firstChild); 1")

    private fun backs() = page.eval("window.__backs")

    @Test
    fun theReplyOnTheAppSheet_opensTheStoryOnTheDesktopSite_andIsLeft() {
        open()
        showSheet()
        assertTrue("the story wasn't opened in the layer (${page.pageCalls("url")})", page.waitFor {
            page.pageCalls("url") == "\"layerUrl https://www.facebook.com/stories/10155657906806464/UzpfSVNDOjEwMjk0NzUyMDYxMzg4NTg=/#astryx-reply\""
        })
        assertEquals("the sheet wasn't left by Back", "1", backs())
        // Facebook drawing the sheet again (the same screen) doesn't open it twice.
        page.eval("document.querySelector('.dialog-screen').appendChild(document.createElement('i')); 1")
        Thread.sleep(300)
        assertEquals("1", backs())
    }

    // Back, then Send message again: Facebook shows the same sheet's element again (hidden meanwhile),
    // which v1.55.0 left on the screen (the user's report).
    @Test
    fun theSheetShownAgain_opensTheStoryAgain() {
        open()
        showSheet()
        assertTrue(page.waitFor { backs() == "1" })
        page.eval("document.querySelector('.dialog-screen').style.display = 'none'; 1")
        Thread.sleep(300)
        page.eval("document.querySelector('.dialog-screen').style.display = ''; 1")
        assertTrue("the sheet shown again wasn't taken", page.waitFor { backs() == "2" })
        assertEquals("2", page.eval("window.__pageCalls.length"))
    }

    // Facebook may keep the sheet on the page hidden: that isn't one to take.
    @Test
    fun aHiddenSheet_isLeftAlone() {
        open()
        showSheet(SHEET.replace("class='m bg-s1 dialog-screen'", "class='m bg-s1 dialog-screen' style='display:none'"))
        Thread.sleep(500)
        assertEquals("0", backs())
    }

    @Test
    fun theSheet_isToldByItsOpenAppButton_too() {
        open()
        showSheet(SHEET.replace("Reply to Stories on the app", "Antworten").replace("Join your people in their everyday moments.", "-"))
        assertTrue("the sheet without its English text wasn't taken", page.waitFor { backs() == "1" })
    }

    // In another language (Facebook's, not the reply's) neither its text nor its button's label is
    // English: it's told by its shape, shown soon after a tap at the story's foot (its Send message bar).
    @Test
    fun theSheetInHebrew_afterATapOnTheStorysFoot_isTaken() {
        open()
        tapFoot()
        showSheet(HEBREW_SHEET)
        assertTrue("the Hebrew sheet wasn't taken (${page.pageCalls("url")})", page.waitFor { backs() == "1" })
    }

    @Test
    fun theSheetInHebrew_withNoTapOnTheStorysFoot_isLeftAlone() {
        open()
        page.eval("document.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, clientY: 40 })); 1")
        showSheet(HEBREW_SHEET)
        Thread.sleep(500)
        assertEquals("0", backs())
    }

    private fun tapFoot() = page.eval("document.dispatchEvent(new PointerEvent('pointerdown', { bubbles: true, clientY: innerHeight - 20 })); 1")

    @Test
    fun anotherScreenOverAStory_isLeftAlone() {
        open()
        showSheet("<div data-mcomponent='MScreen' class='m dialog-screen' role='dialog'>" +
            "<div role='button' data-action-id='1'>Mute</div><div role='button' data-action-id='2'>Report story</div></div>")
        Thread.sleep(500)
        assertEquals("", page.pageCalls("url").removeSurrounding("\""))
        assertEquals("0", backs())
    }

    @Test
    fun theSheetOffAStory_isLeftAlone() {
        open(path = "/")
        showSheet()
        Thread.sleep(500)
        assertEquals("", page.pageCalls("url").removeSurrounding("\""))
        assertEquals("0", backs())
    }

    private companion object {
        const val PIXEL = "data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7"
        const val STORY_PATH = "/stories/10155657906806464/UzpfSVNDOjEwMjk0NzUyMDYxMzg4NTg=/"
        const val STORY = "<div data-mcomponent='MScreen' class='m'><div class='m'>" +
            "<div role='button' data-action-id='3'><span>Send message</span></div></div></div>"
        const val SHEET = "<div data-mcomponent='MScreen' class='m bg-s1 dialog-screen' role='dialog'>" +
            "<div class='m fixed-container bottom'><div role='img'><img src='$PIXEL' style='width:80px;height:80px;border-radius:50%'></div>" +
            "<h1><span>Reply to Stories on the app</span></h1><div><span>Join your people in their everyday moments.</span></div>" +
            "<div role='button' aria-label='Open app' data-action-id='4'><span>Open app</span></div>" +
            "<div role='button' data-action-id='5'><span>x</span></div></div></div>"
        // The same sheet with Facebook in Hebrew (its words as they might read).
        val HEBREW_SHEET = SHEET.replace("Reply to Stories on the app", "להגיב לסטוריז באפליקציה")
            .replace("Join your people in their everyday moments.", "הצטרפו לאנשים שלכם")
            .replace("aria-label='Open app'", "aria-label='פתח את האפליקציה'").replace(">Open app<", ">פתח את האפליקציה<")
    }
}
