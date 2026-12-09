package com.astryx.book.ui.screens
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.astryx.book.PageFixture
import com.astryx.book.ui.screens.PageBars.GROUP_BAR
import com.astryx.book.ui.screens.PageBars.PAGE_BAR
import com.eepiemi.materialbook.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Settings gear scripts.js puts in a page's top bar (a Page, Comments, a group...) makes the title
 * narrower. m.facebook.com cuts the title to fit the full width on its server (adding its own
 * "..."), so the narrower box cut it again mid-word ("Comments" became "Comr"). The bars are
 * [PageBars]'.
 */
@RunWith(AndroidJUnit4::class)
class PageTitleJsTest {

    private class Harness {
        private val page = PageFixture(width = 1080, height = 2000)

        fun load(body: String) {
            page.load(
                "https://m.facebook.com/story.php",
                "<html><head><meta name='viewport' content='width=device-width'></head>" +
                    "<body style='margin:0'>$body</body></html>"
            )
            page.run(R.raw.scripts)
        }

        fun eval(js: String) = page.eval(js)

        fun waitFor(js: String, ms: Long = 5000) = page.waitFor(ms) { eval(js) == "true" }
    }

    @Test
    fun theTitle_endsWithItsOwnEllipsis_besideTheGear() {
        val h = Harness()
        h.load(PAGE_BAR)
        assertTrue("no gear", h.waitFor("!!document.getElementById('custom-settings-btn-page')", 6000))
        val text = "document.getElementById('title-text')"
        assertEquals("\"ellipsis\"", h.eval("getComputedStyle($text).textOverflow"))
        assertEquals("\"hidden\"", h.eval("getComputedStyle($text).overflowX"))
        // In the title's own font, so the ellipsis looks like the rest of it.
        assertEquals(
            h.eval("getComputedStyle(document.getElementById('title-span')).fontWeight"),
            h.eval("getComputedStyle($text).fontWeight")
        )
        assertGearBetweenTitleAndButtons(h, "buttons")
    }

    // A group's bar (opened from a notification, 2026-12-08) has its ⋯ and Search as two items of
    // their own, not in one box: the gear never showed there, so the page had no way to Settings.
    // Its icons are white on the group's colour, and the gear's must be too.
    @Test
    fun aGroupsBar_withItsButtonsAsSeparateItems_getsTheGear_inItsIconsColour() {
        val h = Harness()
        h.load(GROUP_BAR)
        assertTrue("no gear", h.waitFor("!!document.getElementById('custom-settings-btn-page')", 6000))
        assertGearBetweenTitleAndButtons(h, "more")
        assertEquals("\"rgb(255, 255, 255)\"", h.eval("getComputedStyle($GEAR.querySelector('svg')).fill"))
        // Search stays where it was, at the bar's end.
        assertEquals("true", h.eval(
            "(function (s, m) { return s.top === m.top && s.left >= m.right - 1; })(" +
                "document.getElementById('search').getBoundingClientRect(), document.getElementById('more').getBoundingClientRect())"
        ))
    }

    // The gear in the bar's row, after the title and before the bar's first button ([firstButton]),
    // which keeps its place.
    private fun assertGearBetweenTitleAndButtons(h: Harness, firstButton: String) {
        val boxes = "[document.getElementById('title'), $GEAR, document.getElementById('$firstButton'), " +
            "document.getElementById('bar').firstElementChild].map(function (e) { return e.getBoundingClientRect(); })"
        val shown = h.eval("JSON.stringify($boxes.map(function (r) { return [r.left, r.top, r.right, r.bottom]; }))")
        assertEquals("title, gear, button, Back (left, top, right, bottom): $shown", "true", h.eval(
            "(function (b) { return b[0].right <= b[1].left + 1 && b[1].right <= b[2].left + 1 && " +
                "b[1].top === b[3].top && b[2].top === b[3].top; })($boxes)"
        ))
    }

    private companion object {
        const val GEAR = "document.getElementById('custom-settings-btn-page')"
    }
}
