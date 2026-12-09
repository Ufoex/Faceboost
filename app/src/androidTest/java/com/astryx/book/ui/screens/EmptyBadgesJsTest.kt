package com.astryx.book.ui.screens
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.astryx.book.PageFixture
import com.eepiemi.materialbook.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * empty_badges.js: a tab badge m.facebook.com shows with no number (its count emptied while the
 * badge was hidden, then the badge shown again: a red blob over Home's icon on the user's phone,
 * 2026-12-06) is hidden until its number comes. The tab is built as read on the emulator
 * (2026-12-08): a badge's ring, disc and number layers under one "hidden" key, Facebook's
 * ref-hidden class hiding them, and the number's text under the "count" key.
 */
@RunWith(AndroidJUnit4::class)
class EmptyBadgesJsTest {

    private val page = PageFixture(width = 1080, height = 2000)

    private fun open(count: String, shown: Boolean = true) {
        page.load("https://m.facebook.com/", tab(count, if (shown) "" else " ref-hidden"))
        page.run(R.raw.empty_badges)
    }

    // Whether the badge's layers are drawn: all three, or none.
    private fun drawn(): String = page.eval(
        "(function () { var v = [].map.call(document.querySelectorAll('[data-hidden-ref-key]'), function (l) {" +
            " return getComputedStyle(l).visibility; }); return v.every(function (s) { return s === 'visible'; }) ? 'all' :" +
            " v.every(function (s) { return s === 'hidden'; }) ? 'none' : v.join(','); })()"
    ).removeSurrounding("\"")

    private fun setCount(text: String) = page.eval("document.querySelector('[data-markup-text-ref-key]').innerHTML = '$text'; 1")

    @Test
    fun aBadgeShownWithNoNumber_isHidden_untilItsNumberComes() {
        open(count = "")
        assertTrue("a badge with no number is drawn (${drawn()})", page.waitFor { drawn() == "none" })
        setCount("15+")
        assertTrue("the badge isn't drawn once its number came (${drawn()})", page.waitFor { drawn() == "all" })
        setCount("")
        assertTrue("the badge emptied again is drawn (${drawn()})", page.waitFor { drawn() == "none" })
    }

    @Test
    fun aBadgeWithItsNumber_staysDrawn() {
        open(count = "9")
        Thread.sleep(500)
        assertEquals("all", drawn())
    }

    // Facebook draws a badge again by putting back its own attributes, which drops ours.
    @Test
    fun aBadgeFacebookDrawsAgain_isHiddenAgain() {
        open(count = "")
        assertTrue(page.waitFor { drawn() == "none" })
        page.eval("[].forEach.call(document.querySelectorAll('[data-astryx-empty-badge]'), function (l) { l.removeAttribute('data-astryx-empty-badge'); }); 1")
        assertTrue("a badge drawn again with no number is drawn (${drawn()})", page.waitFor { drawn() == "none" })
    }

    // Facebook's own hiding is left alone: a hidden badge with its number stays hidden.
    @Test
    fun aBadgeFacebookHides_staysHidden() {
        open(count = "3", shown = false)
        Thread.sleep(500)
        assertEquals("none", drawn())
    }

    private companion object {
        // Home's tab with its new-posts pill: ring, disc and number, [hidden] added to each layer's class.
        fun tab(count: String, hidden: String) =
            "<style>.ref-hidden { visibility: hidden; }</style>" +
                "<div role='tablist'><div role='tab' aria-label='feed, 1 of 5'>" +
                "<div class='m$hidden' data-hidden-ref-key='feed.pill.jewel.hidden' style='width:26px;height:21px'></div>" +
                "<div class='m$hidden' data-hidden-ref-key='feed.pill.jewel.hidden' style='width:24px;height:19px'></div>" +
                "<div class='m$hidden' data-hidden-ref-key='feed.pill.jewel.hidden' style='width:26px;height:16px'>" +
                "<div class='native-text' data-markup-text-ref-key='feed.pill.jewel.count'>$count</div></div>" +
                "</div></div>"
    }
}
