package com.astryx.book.ui.screens

/**
 * m.facebook.com's top bar of a page that isn't Home (a Page, a post's comments, a group), as
 * read on the emulator: Back, the title and the bar's buttons, stacked with negative top margins
 * and fixed left offsets. Shared by the tests of what scripts.js finds in it (`PageTitleJsTest`)
 * and of what goes under it (`TabBarCopyJsTest`).
 */
internal object PageBars {
    // Back (its icon put in by script: a private-use glyph), the title "Comments" in a box sized
    // for the full width ([titleWidth]), then [buttons]; the bar's box is `#bar`.
    fun pageBar(titleWidth: Int, buttons: String, barStyle: String = "") =
        "<div id='bar' style='display:flex;flex-direction:column;width:411px;$barStyle'>" +
            "<div style='height:45px;width:48px'><div role='button'><span id='back'></span></div></div>" +
            "<h1 id='title' style='margin-top:-45px;margin-bottom:0;height:45px;width:${titleWidth}px;margin-left:48px;overflow:hidden;font-size:16px'>" +
            "<div style='margin-top:12px;height:21px;width:${titleWidth}px'>" +
            "<div id='title-text' style='white-space:pre'><span id='title-span' style='font-weight:700'>Comments</span></div>" +
            "</div></h1>" +
            buttons +
            "</div>" +
            "<script>document.getElementById('back').textContent = String.fromCodePoint(0xF30DF);</script>"

    // A Page's or a post's bar: the buttons in one box.
    val PAGE_BAR = pageBar(
        315,
        "<div id='buttons' style='margin-top:-45px;height:45px;margin-left:363px;width:48px'>" +
            "<div role='button'>S</div></div>"
    )

    // A group's: ⋯ and Search each a button of the bar, white on the group's colour.
    val GROUP_BAR = pageBar(
        261,
        "<div id='more' role='button' style='margin-top:-45px;height:45px;margin-left:309px;width:49px'>" +
            "<span style='color:#fff'>M</span></div>" +
            "<div id='search' role='button' style='margin-top:-45px;height:45px;margin-left:358px;width:49px'>" +
            "<span style='color:#fff'>S</span></div>",
        "background:#45a049;"
    )
}
