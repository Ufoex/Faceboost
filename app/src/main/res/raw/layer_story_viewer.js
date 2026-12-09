// Messages layer only. A story opened from a chat (a reply or reaction to a story) shows in the
// desktop site's stories viewer, laid out for a desktop window: a 360 px Stories column (Your story,
// All stories) beside the story, which left the story 24 of 384 px and pushed it off the right edge
// (Galaxy A56, 2026-10-27), and Facebook's top bar (close, logo, account buttons) fixed over the
// story's own header. At phone width both are hidden while a story is open: the story takes the
// whole width (Facebook sizes it again on resize) and Back leaves it, as the bar's close did.
// Found by the column's navigation (taller than half the window, at least half its width) and by the
// bar's boxes (fixed at the top, no taller than the bar). The same goes for the user's own stories
// opened on Facebook's stories page after Share to story (open_own_story.js, which marks the page):
// the viewer then stays at www.facebook.com/stories, and the column is the page's own, not in a
// dialog. A story's reply bar (its message box beside the reactions, in one centred row 690 px wide
// under the story, read on a Galaxy A56, 2026-12-01) ran off both sides of the screen: it's fitted to
// the screen's width, the reactions made smaller beside the box and hidden while the box has the
// focus, and the box's text area (a fixed 248 px in Facebook's style) made to take the box's width,
// so its text wraps before the emoji and Send buttons. The bar stays under the story, its foot where
// Facebook put it, and grows upwards (a long reply) with an opaque box, so the story's own text
// never shows through it. A story opened for a reply from the main view
// (story_reply.js, its address marked #astryx-reply) gets Facebook's "Click to view story" pressed,
// as it waits for a click before it plays, and then its message box tapped by the app (AstryxPage
// `tapReplyBox`, a real tap: a script's focus() brings up no keyboard), as the user's tap on the
// mobile site's Send message was for typing. ES5, like the PiP scripts.
(function () {
  if (window.__astryxStoryViewerInstalled) return;
  window.__astryxStoryViewerInstalled = true;

  // Its own mark, apart from story_layout.js's (which took both off the page).
  var HIDE = 'data-astryx-viewer-hide';
  var ON = 'astryx-story-viewer';
  var NARROW = 720; // two of the Stories column's widths
  var BAR_HEIGHT = 64;
  var MAX_LEVELS = 8;
  var ROW = 'data-astryx-reply-row';
  var BOX = 'data-astryx-reply-box';
  var FILL = 'data-astryx-reply-fill';
  var REACT = 'data-astryx-reply-reactions';
  var TYPING = 'data-astryx-reply-typing';
  var ROW_LEVELS = 12;
  var REACTIONS = 5; // the reactions' buttons: Like, Love, Care, Haha, Wow, Sad, Angry
  var GAP = 8;
  var REACTIONS_ZOOM = 0.6;
  var REPLY_MARK = '#astryx-reply';
  var VIEW_MS = 20000;

  var style = document.createElement('style');
  style.textContent = 'html.' + ON + ' [' + HIDE + '] { display: none !important; }' +
    // Facebook centres the row on a point under the story (translate -50%, -50%): its foot is kept
    // there (half its first height below the point) as a long reply makes it taller.
    'html.' + ON + ' [' + ROW + '] { width: var(--astryx-reply-width) !important; height: auto !important;' +
    ' align-items: flex-end !important; column-gap: ' + GAP + 'px !important;' +
    ' transform: translate(-50%, calc(-100% + var(--astryx-reply-half))) !important; }' +
    'html.' + ON + ' [' + BOX + '] { flex: 1 1 0 !important; min-width: 0 !important; width: auto !important;' +
    ' background: #000 !important; }' +
    'html.' + ON + ' [' + FILL + '] { flex: 1 1 auto !important; min-width: 0 !important; width: auto !important; }' +
    'html.' + ON + ' [' + REACT + '] { flex: 0 0 auto !important; width: auto !important; zoom: ' + REACTIONS_ZOOM + '; }' +
    'html.' + ON + ' [' + ROW + '][' + TYPING + '] [' + REACT + '] { display: none !important; }';
  (document.head || document.documentElement).appendChild(style);

  function isStoryPage() {
    var path = location.pathname;
    if (/^\/stories\/?$/.test(path)) return !!window.__astryxSharedStoryOpen;
    return /^\/stories\/[^\/]+/.test(path) && path.indexOf('/stories/create') !== 0;
  }

  var viewAsked = location.hash === REPLY_MARK ? Date.now() : 0;
  if (viewAsked) history.replaceState(history.state, '', location.pathname + location.search);
  var replyAsked = viewAsked;
  var lastBox = '';

  // Once the story's message box shows (after Click to view story, where there is one) and has
  // stayed put on the screen since the last look, the app is asked to tap it, once.
  function tapReplyBox() {
    if (!replyAsked) return;
    if (Date.now() - replyAsked > VIEW_MS) { replyAsked = 0; return; }
    var box = document.querySelector('[' + ROW + '] [role="textbox"]');
    var r = box && box.getBoundingClientRect();
    if (!r || !r.width || r.left < 0 || r.right > innerWidth || r.top < 0 || r.bottom > innerHeight) return;
    var at = Math.round(r.left) + ',' + Math.round(r.top) + ',' + Math.round(r.width);
    // Looked at again soon, whether or not the page changes meanwhile.
    if (at !== lastBox) { lastBox = at; schedule(); return; }
    replyAsked = 0;
    if (window.AstryxPage) window.AstryxPage.postMessage(JSON.stringify({
      call: 'tapReplyBox', x: r.left + r.width / 2, y: r.top + r.height / 2, width: innerWidth
    }));
  }

  // The reply bar: the message box's ancestor that also holds the reactions (a dialog of buttons).
  function fitReplyBar() {
    var boxes = document.querySelectorAll('[role="textbox"][contenteditable="true"]');
    for (var i = 0; i < boxes.length; i++) {
      for (var row = boxes[i].parentElement, n = 0; row && n < ROW_LEVELS; row = row.parentElement, n++) {
        var reactions = row.querySelector('[role="dialog"]');
        if (!reactions) continue;
        if (reactions.querySelectorAll('[role="button"]').length < REACTIONS) break;
        if (!row.offsetWidth) break;
        // The viewer is drawn scaled: the row's own pixels are wider than the screen's.
        var scale = row.getBoundingClientRect().width / row.offsetWidth;
        row.style.setProperty('--astryx-reply-width', (innerWidth - 2 * GAP) / scale + 'px');
        if (!row.hasAttribute(ROW)) row.style.setProperty('--astryx-reply-half', row.offsetHeight / 2 + 'px');
        row.setAttribute(ROW, 'true');
        // The text area's boxes as wide as it (Facebook's fixed width) up to the box's own.
        var width = boxes[i].offsetWidth;
        for (var box = boxes[i]; box.parentElement !== row; box = box.parentElement) {
          if (box.offsetWidth === width) box.setAttribute(FILL, 'true');
        }
        box.setAttribute(BOX, 'true');
        for (var other = row.firstElementChild; other; other = other.nextElementSibling) {
          if (other.contains(reactions)) other.setAttribute(REACT, 'true');
        }
        break;
      }
    }
  }

  // The box being typed in (the focus in the bar): the reactions give way.
  function typing(e) {
    var row = e.target && e.target.closest && e.target.closest('[' + ROW + ']');
    if (!row) return;
    if (e.type === 'focusin') row.setAttribute(TYPING, 'true');
    else row.removeAttribute(TYPING);
  }
  document.addEventListener('focusin', typing, true);
  document.addEventListener('focusout', typing, true);

  // "Click to view story": a button over most of the story, holding only its words.
  function pressView() {
    if (!viewAsked) return;
    if (Date.now() - viewAsked > VIEW_MS) { viewAsked = 0; return; }
    var buttons = document.querySelectorAll('[role="button"]:not([aria-label])');
    for (var i = 0; i < buttons.length; i++) {
      var r = buttons[i].getBoundingClientRect();
      if (r.width < innerWidth / 2 || r.height < innerHeight / 3) continue;
      if (buttons[i].querySelector('img, video, svg, [role="button"]') || !(buttons[i].innerText || '').trim()) continue;
      viewAsked = 0;
      buttons[i].click();
      return;
    }
  }

  function hide(e) {
    if (e.hasAttribute(HIDE)) return false;
    e.setAttribute(HIDE, 'true');
    return true;
  }

  // The Stories column: the navigation's ancestor just below the row it shares with the story.
  function hideColumn(dialog) {
    var navs = dialog.querySelectorAll('[role="navigation"]');
    var hidden = false;
    for (var i = 0; i < navs.length; i++) {
      var r = navs[i].getBoundingClientRect();
      if (r.height < innerHeight * 0.5 || r.width < innerWidth * 0.5) continue;
      var column = navs[i];
      for (var n = 0; n < MAX_LEVELS && column.parentElement && column.parentElement !== dialog; n++) {
        if (column.parentElement.getBoundingClientRect().width > r.width + 1) break;
        column = column.parentElement;
      }
      if (hide(column)) hidden = true;
    }
    return hidden;
  }

  // The top bar: the fixed boxes at the top that hold its buttons, links and search box (the close
  // button is the viewer's, the account buttons are Facebook's banner, outside the viewer's dialog).
  function hideBar() {
    var items = document.querySelectorAll('[role="button"], [role="navigation"], a, input');
    var hidden = false;
    for (var i = 0; i < items.length; i++) {
      var r = items[i].getBoundingClientRect();
      if (r.height === 0 || r.bottom > BAR_HEIGHT) continue;
      for (var e = items[i], n = 0; e && n < MAX_LEVELS; e = e.parentElement, n++) {
        if (getComputedStyle(e).position !== 'fixed') continue;
        var box = e.getBoundingClientRect();
        if (box.top <= BAR_HEIGHT / 4 && box.bottom <= BAR_HEIGHT && hide(e)) hidden = true;
        break;
      }
    }
    return hidden;
  }

  function update() {
    var story = isStoryPage();
    if (story) pressView();
    var on = story && innerWidth < NARROW;
    document.documentElement.classList.toggle(ON, on);
    if (!on) return;
    var dialogs = document.querySelectorAll('[role="dialog"]');
    var hidden = hideBar();
    for (var i = 0; i < dialogs.length; i++) {
      if (hideColumn(dialogs[i])) hidden = true;
    }
    if (window.__astryxSharedStoryOpen && hideColumn(document.body)) hidden = true;
    fitReplyBar();
    tapReplyBox();
    // Facebook sizes the story for the space it has only when the window resizes.
    if (hidden) window.dispatchEvent(new Event('resize'));
  }

  // The story's progress bar changes the page all the time: look again at most every 200 ms.
  var pending = null;
  function schedule() {
    if (pending) return;
    pending = setTimeout(function () { pending = null; update(); }, 200);
  }

  update();
  new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
  window.addEventListener('popstate', schedule);
  window.addEventListener('resize', schedule);
})();
