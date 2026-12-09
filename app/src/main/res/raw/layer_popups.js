// Messages layer: Facebook's desktop popups (a message's "Show more emojis", the message box's emoji,
// sticker and GIF pickers) on a phone. Read on the emulator 2026-11-24, after the user's report that
// a tap on a reaction's "+" showed nothing:
// - They focus their search box as they open. On a phone that brings up the keyboard, and Facebook
//   closes the popup at once (the reactions picker was drawn and removed 0.3 s later). A box a popup
//   focuses by itself is let go, so the popup stays; a tap on the box focuses it as usual (and the
//   keyboard still closes it: Facebook's, not held by holding the page's resize events).
// - Facebook places a popup by an inline top, as its desktop layout has room for: the message box's
//   emoji picker went below the screen's bottom. One that runs off the screen is moved back onto it.
// - Its chat dock (the small chat windows at the bottom right) is hidden on pages other than Messages
//   (2026-12-01: it covered the profile Edit photos opens).
// The story creator's popups are story_layout.js's. ES5, like the PiP scripts.
(function () {
  if (window.__astryxLayerPopups) return;
  window.__astryxLayerPopups = true;
  var TAP_MS = 1000;
  var MARGIN = 8;
  var tapped = null;
  var tappedAt = 0;
  document.addEventListener('pointerdown', function (event) {
    tapped = event.target;
    tappedAt = Date.now();
  }, true);

  function tappedOn(box) {
    if (!tapped || Date.now() - tappedAt >= TAP_MS) return false;
    return tapped === box || box.contains(tapped) || (typeof tapped.contains === 'function' && tapped.contains(box));
  }

  document.addEventListener('focusin', function (event) {
    var box = event.target;
    if (!box || box.tagName !== 'INPUT' || !box.closest('[role="dialog"]') || tappedOn(box)) return;
    box.blur();
  }, true);

  // A dialog's host Facebook placed by an inline top, moved by as much as it runs off the screen.
  function fit(dialog) {
    var host = dialog;
    while (host && !(host.style && host.style.position === 'absolute' && host.style.top)) host = host.parentElement;
    if (!host) return;
    // The dialog may be taller than its host (the emoji picker: 313 px in a host of 283).
    var hostBox = host.getBoundingClientRect();
    var dialogBox = dialog.getBoundingClientRect();
    var top = Math.min(hostBox.top, dialogBox.top);
    var bottom = Math.max(hostBox.bottom, dialogBox.bottom);
    if (bottom - top <= 0 || bottom - top > window.innerHeight - 2 * MARGIN) return;
    var off = 0;
    if (bottom > window.innerHeight - MARGIN) off = window.innerHeight - MARGIN - bottom;
    else if (top < MARGIN) off = MARGIN - top;
    if (off) host.style.top = (parseFloat(host.style.top) + off) + 'px';
  }

  function fitAll() {
    var dialogs = document.querySelectorAll('[role="dialog"]');
    for (var i = 0; i < dialogs.length; i++) fit(dialogs[i]);
  }

  // Back (messages_layer_nav.js __astryxLayerBack): an open popup (a dialog, the reactions bar's menu)
  // is closed before anything else: by Escape, as on the desktop site; one still open at the next
  // Back by its own close button, the one at its top right corner (Facebook's Edit post ignores
  // Escape: read on the emulator, 2026-12-02; it asks itself before discarding changes); one that
  // stayed after both is passed over, so Back never stops on it (until it's closed: Facebook may
  // show it again).
  var escaped = [];
  var buttoned = [];
  function onScreen(popup) {
    var box = popup.getBoundingClientRect();
    return popup.isConnected && box.width > 0 && box.height > 0 && box.bottom > 0 && box.top < window.innerHeight;
  }
  // A popup's close button: a button within CORNER px of its top right corner, in a popup big
  // enough to have one (CLOSABLE px each way), else in the nearest dialog holding it that is (the
  // desktop Edit post: a 60 px "Edit post" dialog, its header, inside the editor's, read on the
  // emulator 2026-12-02). A story's reactions bar is a dialog too, 42 px tall and in no other: its
  // corner button is a reaction (Sad), which a Back must never send.
  var CORNER = 80;
  var CLOSABLE = 200;
  function cornerButton(popup) {
    for (var p = popup; p; p = p.parentElement && p.parentElement.closest('[role="dialog"]')) {
      var box = p.getBoundingClientRect();
      if (box.width < CLOSABLE || box.height < CLOSABLE) continue;
      return [].filter.call(p.querySelectorAll('[role="button"]'), function (button) {
        var r = button.getBoundingClientRect();
        return r.width > 0 && r.top - box.top < CORNER && box.right - r.right < CORNER;
      })[0] || null;
    }
    return null;
  }
  window.__astryxClosePopup = function () {
    escaped = escaped.filter(onScreen);
    buttoned = buttoned.filter(onScreen);
    var open = [].filter.call(document.querySelectorAll('[role="dialog"], [role="menu"]'), function (popup) {
      return buttoned.indexOf(popup) < 0 && onScreen(popup);
    });
    var popup = open[open.length - 1];
    if (!popup) return false;
    if (escaped.indexOf(popup) >= 0) {
      buttoned.push(popup);
      var close = cornerButton(popup);
      if (!close) return window.__astryxClosePopup();
      close.click();
      return true;
    }
    escaped.push(popup);
    ['keydown', 'keyup'].forEach(function (type) {
      popup.dispatchEvent(new KeyboardEvent(type, { key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true }));
    });
    return true;
  };

  // Facebook's chat dock: the small chat windows (and their bubbles) the desktop site reopens at the
  // screen's bottom right on any page. At phone width a window covers most of the page: the profile
  // Edit photos opens was hidden under the last chat (the user's report, 2026-12-01). Off Messages it's
  // hidden, not closed (the chats stay open on the desktop site), and shown again on Messages. The
  // dock is the outermost fixed box around a chat window's Close or the dock's New message button
  // (English labels: the only ones read so far).
  var DOCK_BUTTONS = '[aria-label="Close chat"], [aria-label="New message"]';
  var DOCK = 'data-astryx-chat-dock';
  function hideChatDock() {
    var onMessages = location.pathname.indexOf('/messages') === 0;
    // Set only when it changes: a style written re-runs this (the observer watches styles).
    [].forEach.call(document.querySelectorAll('[' + DOCK + ']'), function (dock) {
      var display = onMessages ? dock.getAttribute(DOCK) : 'none';
      if (dock.style.display !== display) dock.style.display = display;
    });
    if (onMessages) return;
    [].forEach.call(document.querySelectorAll(DOCK_BUTTONS), function (button) {
      var dock = null;
      for (var e = button; e && e !== document.body; e = e.parentElement) {
        if (getComputedStyle(e).position === 'fixed') dock = e;
      }
      if (!dock || dock.hasAttribute(DOCK)) return;
      dock.setAttribute(DOCK, dock.style.display);
      dock.style.display = 'none';
    });
  }

  var pending = false;
  new MutationObserver(function () {
    if (pending) return;
    pending = true;
    requestAnimationFrame(function () { pending = false; fitAll(); hideChatDock(); });
  }).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['style'] });
  // A dock already there when this runs (the layer's page loaded with it).
  hideChatDock();
})();
