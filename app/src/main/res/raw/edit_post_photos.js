// "Edit photos" on m.facebook.com's Edit post screen (main view). That screen edits a posted post's
// text and audience only: its photos show as a strip under a "Photos/videos" heading, with no way to
// add or remove one (read on the user's phone, 2026-12-01), which the desktop site's Edit post has.
// The button opens the user's profile on the desktop site in the Messages layer
// (www.facebook.com/me; AstryxPage `layerUrl`, which the main view allows for that address), where
// the post's ⋯ > Edit post adds and removes photos. The post itself can't be opened there: the
// mobile site never gives the page its id.
// The screen is told by its shape, in any language: an MScreen outside the new-post composer
// (/composer/) holding the post's text box and, after it, a screen-wide row of the post's thumbnails
// (server images; sideways-scrolling when there are several), whose heading is the text block right
// above the row. The post's own page ("Your post") has a text box too, for a comment, in a bar fixed
// at the screen's foot and after the post in the page: taken for this one, it put the button on the
// post (on a reaction icon, the post's text over several photos; 2026-12-06, the user's phone). The
// button's word comes from the app (window.__astryxStrings.editPhotos). A finger's tap is told by
// where it went down and up, not by the click (Facebook's screen takes touches itself: v1.53's
// click-only button did nothing on the phone). ES5, like the PiP scripts.
(function () {
  if (window.__astryxEditPostPhotos) return;
  window.__astryxEditPostPhotos = true;
  var PROFILE_URL = 'https://www.facebook.com/me';
  var MARK = 'data-astryx-edit-photos';

  function label() {
    return (window.__astryxStrings && window.__astryxStrings.editPhotos) || 'Edit photos';
  }

  // A bar fixed (or sticky) on the screen holds el: the post page's comment box is in one.
  function inBar(el) {
    for (var node = el; node && node.nodeType === 1; node = node.parentElement) {
      var position = getComputedStyle(node).position;
      if (position === 'fixed' || position === 'sticky') return true;
    }
    return false;
  }

  // The post's text box on an Edit post screen: one in the screen's flow, not a bar's.
  function editBox(screen) {
    var boxes = screen.querySelectorAll('textarea, [contenteditable="true"]');
    for (var i = 0; i < boxes.length; i++) if (!inBar(boxes[i])) return boxes[i];
    return null;
  }

  // The row of the post's pictures on an Edit post screen, or null: the screen-wide box around its
  // first thumbnail (a server image 60 to 200 px square; the author's picture is smaller, the
  // composer's photos larger), after the post's text box. Several photos scroll sideways in it, one
  // doesn't (a one-photo post on the emulator, 2026-12-02: a script that looked only for a scrolling
  // box gave it no button).
  function photoStrip(screen) {
    var box = editBox(screen);
    if (!box) return null;
    var width = document.documentElement.clientWidth;
    var images = screen.querySelectorAll('[data-mcomponent="ServerImageArea"] img');
    for (var i = 0; i < images.length; i++) {
      var r = images[i].getBoundingClientRect();
      if (r.width < 60 || r.width > 200 || Math.abs(r.width - r.height) > 8) continue;
      if (!(box.compareDocumentPosition(images[i]) & Node.DOCUMENT_POSITION_FOLLOWING)) continue;
      for (var row = images[i].parentElement; row && row !== screen; row = row.parentElement) {
        if (row.getAttribute('data-mcomponent') === 'MContainer' && row.getBoundingClientRect().width >= width * 0.9) return row;
      }
    }
    return null;
  }

  // The strip's heading ("Photos/videos"): the last text block that ends above the strip's top.
  function heading(screen, strip) {
    var top = strip.getBoundingClientRect().top;
    var best = null;
    var texts = screen.querySelectorAll('[data-mcomponent="ServerTextArea"]');
    for (var i = 0; i < texts.length; i++) {
      var r = texts[i].getBoundingClientRect();
      if (r.height > 0 && r.bottom <= top + 2 && top - r.bottom < 40) best = texts[i];
    }
    return best;
  }

  function addButton(row) {
    var button = document.createElement('div');
    button.setAttribute(MARK, '');
    button.setAttribute('role', 'button');
    button.textContent = label();
    // On the heading's row, at the screen's right edge (the heading's block is only as wide as its
    // text): its right side 12 px from the screen's.
    var left = document.documentElement.clientWidth - row.getBoundingClientRect().left - 12;
    button.style.cssText = 'position:absolute;top:50%;left:' + left + 'px;transform:translate(-100%,-50%);' +
      'padding:4px 12px;border-radius:16px;background:#1877F2;color:#fff;font:600 14px/20px sans-serif;' +
      'white-space:nowrap;cursor:pointer;z-index:2';
    // A click (a screen reader, a script) opens it too.
    button.addEventListener('click', function (event) {
      event.preventDefault();
      event.stopPropagation();
      open();
    }, true);
    if (getComputedStyle(row).position === 'static') row.style.position = 'relative';
    row.style.overflow = 'visible';
    row.appendChild(button);
  }

  // At most one opening a moment (a finger's tap and the click that may follow it).
  var openedAt = 0;
  // The profile, with the post's first line (its own text on this screen) after #astryx-edit= for
  // find_edited_post.js to find the post by there and open its Edit post: a fragment, so it stays in
  // the app (it isn't sent to Facebook). Without text, the profile alone.
  var LINE_MAX = 80;
  function postLine() {
    var button = document.querySelector('[' + MARK + ']');
    var screen = button && button.closest('[data-mcomponent="MScreen"]');
    var box = screen && editBox(screen);
    var text = box ? (box.value !== undefined && box.tagName === 'TEXTAREA' ? box.value : box.innerText) : '';
    var line = (text || '').split('\n').map(function (s) { return s.trim(); }).filter(Boolean)[0] || '';
    return line.slice(0, LINE_MAX);
  }
  function open() {
    if (Date.now() - openedAt < 1000) return;
    openedAt = Date.now();
    var line = postLine();
    var url = PROFILE_URL + (line ? '#astryx-edit=' + encodeURIComponent(line) : '');
    if (window.AstryxPage) window.AstryxPage.postMessage(JSON.stringify({ call: 'layerUrl', url: url }));
  }

  // A finger's tap on the button, told by where it went down and up, not by the click: Facebook's
  // screen takes touches itself, and on the phone (v1.53) a tap on the button gave it no click.
  var TAP_MS = 800;
  var TAP_MOVE = 12;
  var down = null;
  function onButton(event) {
    var button = document.querySelector('[' + MARK + ']');
    if (!button) return false;
    var r = button.getBoundingClientRect();
    return r.width > 0 && event.clientX >= r.left && event.clientX <= r.right && event.clientY >= r.top && event.clientY <= r.bottom;
  }
  document.addEventListener('pointerdown', function (event) {
    down = onButton(event) ? { x: event.clientX, y: event.clientY, at: Date.now() } : null;
    if (down) event.stopPropagation();
  }, true);
  document.addEventListener('pointerup', function (event) {
    var tap = down;
    down = null;
    if (!tap || !onButton(event) || Date.now() - tap.at > TAP_MS) return;
    if (Math.abs(event.clientX - tap.x) > TAP_MOVE || Math.abs(event.clientY - tap.y) > TAP_MOVE) return;
    event.preventDefault();
    event.stopPropagation();
    open();
  }, true);

  function check() {
    if (location.pathname.indexOf('/composer') === 0) return;
    var screens = document.querySelectorAll('[data-mcomponent="MScreen"]');
    for (var i = 0; i < screens.length; i++) {
      var screen = screens[i];
      if (screen.querySelector('[' + MARK + ']')) continue;
      var strip = photoStrip(screen);
      var row = strip && heading(screen, strip);
      if (row) addButton(row);
    }
  }

  var pending = false;
  new MutationObserver(function () {
    if (pending) return;
    pending = true;
    setTimeout(function () { pending = false; check(); }, 200);
  }).observe(document.documentElement, { childList: true, subtree: true });
  check();
})();
