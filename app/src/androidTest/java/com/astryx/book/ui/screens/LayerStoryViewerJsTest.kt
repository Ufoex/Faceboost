package com.astryx.book.ui.screens
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.astryx.book.PageFixture
import com.astryx.book.assertTrue
import com.eepiemi.materialbook.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * layer_story_viewer.js lays out the desktop stories viewer (a story opened from a chat in the
 * Messages layer) for a phone. The fixture is the viewer's layout as read from a Galaxy A56
 * (2026-10-27): a 360 px Stories column (its navigation fixed below the bar) beside the story's pane
 * in one row of the viewer's dialog, the viewer's close button in a fixed box at the top, and
 * Facebook's banner (outside the dialog) with the account buttons in another.
 */
@RunWith(AndroidJUnit4::class)
class LayerStoryViewerJsTest {

    private val page = PageFixture(width = 1080, height = 2000)

    private fun load(url: String, html: String = VIEWER, before: String = "") {
        page.load(url, html)
        page.stubPageCalls()
        if (before.isNotEmpty()) page.eval(before)
        page.eval("window.__resized = 0; window.addEventListener('resize', function () { window.__resized++; }); 1")
        page.run(R.raw.layer_story_viewer)
        Thread.sleep(300)
    }

    private fun eval(js: String) = page.eval(js)

    private fun display(id: String) = eval("getComputedStyle(document.getElementById('$id')).display")
    private fun paneWidth() = eval("document.getElementById('pane').getBoundingClientRect().width").toFloat()
    private fun windowWidth() = eval("innerWidth").toFloat()

    @Test
    fun aStory_takesTheWholeWidth_withoutTheColumnOrTheBar() {
        load(STORY_URL)
        assertEquals("the Stories column is still beside the story", "\"none\"", display("column"))
        assertTrue("the story's pane stayed narrow (${paneWidth()} of ${windowWidth()})", paneWidth() >= windowWidth() - 1)
        assertEquals("the viewer's close button is still over the story", "\"none\"", display("close"))
        assertEquals("Facebook's banner is still over the story", "\"none\"", display("banner"))
        // The story's own header (not fixed) stays.
        assertEquals("\"block\"", display("header"))
        assertTrue("Facebook wasn't told to size the story again", eval("window.__resized").toInt() > 0)
    }

    @Test
    fun backInTheChat_theBarShowsAgain() {
        load(STORY_URL)
        eval("history.pushState({}, '', '/messages/e2ee/t/1/'); document.body.appendChild(document.createElement('p')); 1")
        Thread.sleep(500)
        assertEquals("Facebook's banner stayed hidden in the chat", "\"block\"", display("banner"))
        assertEquals("\"block\"", display("column"))
    }

    @Test
    fun aChatOrTheStoryCreator_isLeftAlone() {
        for (url in listOf("https://www.facebook.com/messages/e2ee/t/1/", "https://www.facebook.com/stories/create/")) {
            load(url)
            assertEquals("$url: the column was hidden", "\"block\"", display("column"))
            assertEquals("$url: the banner was hidden", "\"block\"", display("banner"))
        }
    }

    // After Share to story, open_own_story.js opens the user's stories on Facebook's stories page and
    // marks it: the viewer stays at /stories, beside the page's own column (not in a dialog), under
    // the banner and its search box.
    @Test
    fun yourStoriesOpenedOnTheStoriesPage_takeTheWholeWidth() {
        load(STORIES_URL, STORIES_PAGE, before = "window.__astryxSharedStoryOpen = true; 1")
        assertEquals("the Stories column is still beside the story", "\"none\"", display("column"))
        assertTrue("the story's pane stayed narrow (${paneWidth()} of ${windowWidth()})", paneWidth() >= windowWidth() - 1)
        assertEquals("Facebook's banner is still over the story", "\"none\"", display("banner"))
        assertEquals("Facebook's search box is still over the story", "\"none\"", display("search"))
    }

    // SL-1: after Share to story the creator moves in-page to /stories with story_layout.js still
    // running. It found no story frame there and took its marks off the whole page, the Stories
    // column this script had just hidden included: the column flashed back several times a second,
    // and Facebook sized the story again each time.
    @Test
    fun yourStoriesAfterShare_stayLaidOut_withTheCreatorsScriptStillRunning() {
        page.load("https://www.facebook.com/stories/create", STORIES_PAGE)
        page.run(R.raw.viewport_meta)
        page.run(R.raw.story_layout)
        eval("history.pushState(null, '', '/stories'); window.__astryxSharedStoryOpen = true;" +
            " window.__resized = 0; window.addEventListener('resize', function () { window.__resized++; }); 1")
        page.run(R.raw.layer_story_viewer)
        Thread.sleep(1500)
        assertEquals("the Stories column came back", "\"none\"", display("column"))
        assertTrue("the story was sized again and again (${eval("window.__resized")} resizes)", eval("window.__resized").toInt() <= 2)
        assertEquals("the creator's script still runs on the stories page", "undefined",
            eval("typeof window.__astryxStoryLayout").removeSurrounding("\""))
    }

    // A story's reply bar: the message box and the reactions in one centred row 690 px wide under the
    // story, the viewer drawn at 0.9 (read on a Galaxy A56, 2026-12-01). It ran off both sides of the
    // screen. Fitted, both are on the screen, under the story; the box's text (a fixed 248 px in
    // Facebook's style) wraps before its emoji and Send buttons, and the reactions give way while the
    // box has the focus. A long reply grows the bar upwards, its foot kept, its box opaque over the story.
    @Test
    fun aStorysReplyBar_fitsTheScreen_withItsTextClearOfItsButtons() {
        load(STORY_URL, REPLY_BAR)
        val box = "document.querySelector('[role=textbox]').getBoundingClientRect()"
        val send = "document.getElementById('send').getBoundingClientRect()"
        val reactions = "document.getElementById('reactions').getBoundingClientRect()"
        val story = "document.getElementById('story').getBoundingClientRect()"
        val row = "document.getElementById('row').getBoundingClientRect()"
        fun shape() = "box ${eval("JSON.stringify($box)")}, send ${eval("JSON.stringify($send)")}, row ${eval("JSON.stringify($row)")}"
        // The reactions are made smaller by CSS zoom, whose box a WebView before Chrome 128 reports in
        // its own zoomed units (CI's API 34 emulator): they're found by what's drawn at the row's end.
        assertTrue({ "the reply bar isn't on the screen under the story (${shape()})" }, page.waitFor {
            eval("(function (b, s, w, t) { var hit = document.elementFromPoint(w.right - 6, w.bottom - 6);" +
                " return b.left >= 0 && w.right <= innerWidth && w.bottom <= innerHeight && b.top >= t.bottom &&" +
                " s.right < w.right - 60 && !!hit && !!hit.closest('#reactions'); })($box, $send, $row, $story)") == "true"
        })
        val foot = eval("$box.bottom").toFloat()
        // A long reply: its lines wrap before the Send button, and the bar grows upwards.
        eval("document.querySelector('[role=textbox]').textContent = 'A reply long enough to take three or four lines of the box at phone width, " +
            "to see where its words go'; 1")
        assertTrue({ "the reply's text runs under the Send button (${shape()})" }, page.waitFor {
            eval("(function (b, s) { return b.right <= s.left && b.height > 30; })($box, $send)") == "true"
        })
        assertEquals("the bar's foot moved with a long reply", foot, eval("$box.bottom").toFloat(), 1f)
        assertEquals("the box isn't opaque over the story", "\"rgb(0, 0, 0)\"",
            eval("getComputedStyle(document.querySelector('[data-astryx-reply-box]')).backgroundColor"))
        // Typing: the reactions give way, the box takes the line (a test WebView isn't focused: the
        // focus is sent as its event).
        eval("document.querySelector('[role=textbox]').dispatchEvent(new FocusEvent('focusin', { bubbles: true })); 1")
        assertTrue({ "the reactions stayed beside the box being typed in (${shape()})" }, page.waitFor {
            eval("$reactions.width") == "0" && eval("$send.right / innerWidth").toFloat() > 0.9f
        })
        eval("document.querySelector('[role=textbox]').dispatchEvent(new FocusEvent('focusout', { bubbles: true })); 1")
        assertTrue("the reactions didn't come back after typing", page.waitFor { eval("$reactions.width") != "0" })
    }

    // A story opened from the main view to reply to (story_reply.js, #astryx-reply) waits behind
    // "Click to view story": it's pressed, and the mark leaves the address.
    @Test
    fun aStoryOpenedToReply_getsClickToViewPressed() {
        load("$STORY_URL#astryx-reply", VIEW_GATE)
        assertTrue("Click to view story wasn't pressed", page.waitFor { eval("window.__viewed") == "1" })
        assertEquals("the mark stayed in the address", "\"\"", eval("location.hash"))
    }

    @Test
    fun aStoryOpenedFromAChat_isLeftToItsOwnClick() {
        load(STORY_URL, VIEW_GATE)
        Thread.sleep(500)
        assertEquals("0", eval("window.__viewed"))
    }

    // The user tapped the mobile site's Send message to type: the app is asked to tap the desktop
    // story's message box (a real tap brings up the keyboard), once, at the box.
    @Test
    fun aStoryOpenedToReply_getsItsMessageBoxTapped() {
        load("$STORY_URL#astryx-reply", REPLY_BAR)
        assertTrue({ "no tap asked for (${page.pageCalls("x")})" }, page.waitFor { page.pageCalls("x").startsWith("\"tapReplyBox") })
        assertEquals("the tap isn't on the message box", "true", eval("(function (c, b) { return c.x > b.left && c.x < b.right &&" +
            " c.y > b.top && c.y < b.bottom && c.width === innerWidth; })(window.__pageCalls[0]," +
            " document.querySelector('[role=textbox]').getBoundingClientRect())"))
        Thread.sleep(600)
        assertEquals("the tap was asked for again", "1", eval("window.__pageCalls.length"))
    }

    @Test
    fun aStoryOpenedFromAChat_getsNoTapOnItsBox() {
        load(STORY_URL, REPLY_BAR)
        Thread.sleep(800)
        assertEquals("0", eval("window.__pageCalls.length"))
    }

    @Test
    fun theStoriesPage_withNoStoryOpenedByTheApp_isLeftAlone() {
        load(STORIES_URL, STORIES_PAGE)
        assertEquals("\"block\"", display("column"))
        assertEquals("\"block\"", display("search"))
    }

    companion object {
        private const val HEAD = "<html><head><meta name='viewport' content='width=device-width, initial-scale=1'></head><body style='margin:0'>"
        private const val STORIES_URL = "https://www.facebook.com/stories"
        // Facebook's stories page with the viewer open, as read from a Galaxy A56 (2026-10-27): the
        // banner, its search box in a fixed box of its own, and a row of the column and the story.
        private const val STORIES_PAGE =
            HEAD +
                "<div id='banner' style='position:fixed;top:0;left:0;right:0;height:56px;z-index:3'>" +
                "<div role='navigation' aria-label='Account Controls and Settings'>" +
                "<div role='button' aria-label='Messenger'>m</div></div></div>" +
                "<div id='search' style='position:fixed;top:8px;left:56px;width:120px;height:40px;z-index:4'>" +
                "<input aria-label='Search Facebook' style='width:100px'></div>" +
                "<div id='row' style='display:flex;height:100vh;padding-top:56px;box-sizing:border-box'>" +
                "<div id='column' style='flex:0 1 auto;width:360px'>" +
                "<div role='navigation' style='position:fixed;top:56px;bottom:0;width:360px'>Stories</div></div>" +
                "<div id='pane' style='flex:1 1 auto;position:relative'>" +
                "<div role='button' aria-label='Next story'>&gt;</div></div>" +
                "</div></body></html>"
        private const val STORY_URL = "https://www.facebook.com/stories/1000/UzpfSVNDOjE=/"
        // The story and its reply bar: a row centred on a point at the story's foot (an absolute
        // box of no width), its box's column and the reactions dialog side by side, in a viewer
        // drawn at 0.9.
        private const val REPLY_BAR =
            HEAD +
                "<div style='position:fixed;top:56px;left:0;right:0;bottom:0;display:flex;justify-content:center'>" +
                "<style>.fb-text { width: 248px }</style>" +
                "<div style='position:relative;width:100%;transform:scale(0.9);transform-origin:top center'>" +
                "<div id='story' style='height:640px'>story</div>" +
                "<div style='position:absolute;left:50%;top:640px;width:0'>" +
                "<div id='row' style='position:absolute;left:0;top:22px;width:690px;height:48px;display:flex;justify-content:center;" +
                "transform:translate(-50%,-50%)'>" +
                "<div style='display:flex;flex-direction:column;width:296px'>" +
                "<div style='display:flex;border:1px solid #fff;border-radius:18px;padding:6px 12px'>" +
                "<div class='fb-text' style='display:flex;overflow:hidden'><div class='fb-text' style='overflow:hidden'>" +
                "<div role='textbox' contenteditable='true' aria-label='Send message' class='fb-text'" +
                " style='min-height:20px;white-space:pre-wrap;word-break:break-word;font-size:15px'></div></div></div>" +
                "<div role='button' aria-label='Insert an emoji' style='flex:none;width:22px'>:)</div>" +
                "<div role='button' aria-label='Send' id='send' style='flex:none;width:18px'>&gt;</div></div></div>" +
                "<div style='width:336px'><div role='dialog' aria-label='Reactions' id='reactions' style='display:flex;width:329px;height:42px'>" +
                "<div role='button' aria-label='Like'>1</div><div role='button' aria-label='Love'>2</div>" +
                "<div role='button' aria-label='Care'>3</div><div role='button' aria-label='Haha'>4</div>" +
                "<div role='button' aria-label='Wow'>5</div><div role='button' aria-label='Sad'>6</div>" +
                "<div role='button' aria-label='Angry'>7</div></div></div>" +
                "</div></div></div></div></body></html>"
        // Facebook's "Click to view story" over the story, before it plays.
        private const val VIEW_GATE =
            HEAD +
                "<script>window.__viewed = 0;</script>" +
                "<div style='position:fixed;top:56px;left:16px;right:16px;bottom:16px'>" +
                "<div role='button' onclick='window.__viewed++' style='position:absolute;top:0;left:0;right:0;bottom:0;display:flex;" +
                "align-items:center;justify-content:center'><span>Click to view story</span></div>" +
                "<div role='button' aria-label='Close story viewer' style='position:absolute;top:0;left:0;width:40px;height:40px'>x</div>" +
                "</div></body></html>"
        private const val VIEWER =
            HEAD +
                "<div id='banner' style='position:fixed;top:0;left:0;right:0;height:56px;z-index:3'>" +
                "<a href='/'>Facebook</a><div role='navigation' aria-label='Account Controls and Settings'>" +
                "<div role='button' aria-label='Messenger'>m</div></div></div>" +
                "<div role='dialog' style='position:fixed;top:0;left:0;right:0;bottom:0'>" +
                "<div id='close' style='position:fixed;top:8px;left:16px;width:40px;height:40px;z-index:1'>" +
                "<div role='button' aria-label='Close'>x</div></div>" +
                "<div id='row' style='display:flex;height:100%'>" +
                "<div id='column' style='flex:0 1 auto;width:360px'>" +
                "<div role='navigation' style='position:fixed;top:56px;bottom:0;width:360px'>Stories</div></div>" +
                "<div id='pane' style='flex:1 1 auto;position:relative'>" +
                "<div id='header' style='position:absolute;top:12px;left:4px;right:4px;height:36px'>" +
                "<a href='/me'>Name</a><div role='button' aria-label='Pause'>||</div></div></div>" +
                "</div></div></body></html>"
    }
}
