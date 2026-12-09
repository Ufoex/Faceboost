package com.astryx.book.ui.screens
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.astryx.book.PageFixture
import com.eepiemi.materialbook.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * find_edited_post.js: the user's desktop profile opened by Edit photos with the post's first line
 * after #astryx-edit= is scrolled until a post shows that line (loading older posts), and that post's
 * ⋯ menu (its menu button) > "Edit post" is pressed; the marker leaves the address at once. The
 * profile is shaped as the desktop site's: posts as [role=article], each with its actions button
 * opening a menu of [role=menuitem]; older posts come when the page is scrolled near its end.
 */
@RunWith(AndroidJUnit4::class)
class FindEditedPostJsTest {

    private val page = PageFixture(width = 1080, height = 2000)

    private fun open(line: String) {
        page.load("https://www.facebook.com/profile.php?id=1#astryx-edit=" + java.net.URLEncoder.encode(line, "UTF-8").replace("+", "%20"), PROFILE)
        page.eval("window.__astryxFindPostStepMs = 100; 1")
        page.run(R.raw.find_edited_post)
    }

    @Test
    fun anOlderPost_isScrolledTo_andItsEditPostPressed() {
        open("נוף כרמל וצעדנו בדרך")
        assertTrue("the older post's Edit post was never pressed", page.waitFor(10_000) { page.eval("window.__edited || ''") == "\"old\"" })
        assertEquals("the marker stayed in the address", "\"\"", page.eval("location.hash"))
    }

    @Test
    fun noPostWithTheLine_pressesNothing() {
        open("a line no post has")
        Thread.sleep(6_000)
        assertEquals("\"\"", page.eval("window.__edited || ''"))
    }

    private companion object {
        // Two posts, then an older one that comes once the page is scrolled near its end.
        const val PROFILE = "<style>[role=article]{height:900px;border:1px solid}</style>" +
            "<div id='feed'></div>" +
            "<script>" +
            "function post(id, text) { var a = document.createElement('div'); a.setAttribute('role', 'article');" +
            "  a.innerHTML = '<div role=button aria-haspopup=menu aria-label=\"Actions for this post by Ofir Cohen\">...</div><div>' + text + '</div>';" +
            "  a.firstChild.addEventListener('click', function () { var m = document.createElement('div'); m.setAttribute('role', 'menu');" +
            "    m.innerHTML = '<div role=menuitem>Save post</div><div role=menuitem>Edit post</div>';" +
            "    m.lastChild.addEventListener('click', function () { window.__edited = id; }); document.body.appendChild(m); });" +
            "  document.getElementById('feed').appendChild(a); }" +
            "post('new', 'A walk by the sea'); post('newer', 'Coffee');" +
            "var older = false; window.addEventListener('scroll', function () {" +
            "  if (!older && innerHeight + scrollY > document.body.scrollHeight - 300) { older = true;" +
            "    post('old', '\u05e0\u05d5\u05e3 \u05db\u05e8\u05de\u05dc   \u05d5\u05e6\u05e2\u05d3\u05e0\u05d5\\n\u05d1\u05d3\u05e8\u05da \u05dc\u05d0'); } });" +
            "</script>"
    }
}
