// Main view. m.facebook.com no longer takes replies to stories: a tap on a story's "Send message"
// bar gets a sheet instead, "Reply to Stories on the app" with an Open app button (Facebook's own
// screen, read on a Galaxy A56, 2026-12-01). The desktop site's stories viewer still has the reply
// box: the same story is opened there, in the Messages layer (AstryxPage `layerUrl`, its address on
// www.facebook.com marked #astryx-reply for layer_story_viewer.js), and the sheet is left by Back,
// which takes the main view out of the story too, so it doesn't play on under the layer. The sheet
// is told by its Open app button's label or its English text; in any other language by its shape (a
// round picture, a heading and one wide button with a label) shown soon after a tap at the story's
// foot, where its Send message bar is. ES5, like the PiP scripts.
(function () {
  if (window.__astryxStoryReplyInstalled) return;
  window.__astryxStoryReplyInstalled = true;

  // A story's address: /stories/<its owner's bucket>/<the story card>/.
  var STORY = /^\/stories\/([^\/]+)\/([^\/]+)/;
  // Whether a reply sheet was on the screen at the last look: one coming on screen is taken, each
  // time (Facebook shows the same sheet's element again: v1.55.0 took only the first).
  var shown = false;
  // A tap on the story's foot (its Send message bar) this recently.
  var FOOT = 0.8;
  var TAP_MS = 5000;
  var footTapAt = 0;
  document.addEventListener('pointerdown', function (e) {
    if (STORY.test(location.pathname) && e.clientY > innerHeight * FOOT) footTapAt = Date.now();
  }, true);

  function sheetShape(screen) {
    if (!screen.querySelector('h1')) return false;
    var picture = [].some.call(screen.querySelectorAll('img'), function (img) {
      var r = img.getBoundingClientRect();
      return r.width >= 40 && r.width <= 160 && Math.abs(r.width - r.height) < 2;
    });
    var width = screen.getBoundingClientRect().width;
    var wide = [].filter.call(screen.querySelectorAll('[role="button"][aria-label]'), function (button) {
      return button.getBoundingClientRect().width > width * 0.6;
    });
    return picture && wide.length === 1;
  }

  function isReplySheet(screen) {
    if (screen.querySelector('[aria-label="Open app"]') || /on the app/i.test(screen.innerText || '')) return true;
    return Date.now() - footTapAt < TAP_MS && sheetShape(screen);
  }

  function openInLayer(story) {
    var url = 'https://www.facebook.com/stories/' + story[1] + '/' + story[2] + '/#astryx-reply';
    if (window.AstryxPage) window.AstryxPage.postMessage(JSON.stringify({ call: 'layerUrl', url: url }));
    history.back();
  }

  function onScreen(screen) {
    var r = screen.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  }

  function check() {
    var story = STORY.exec(location.pathname);
    var sheet = null;
    var screens = story ? document.querySelectorAll('.dialog-screen') : [];
    for (var i = 0; i < screens.length && !sheet; i++) {
      if (onScreen(screens[i]) && isReplySheet(screens[i])) sheet = screens[i];
    }
    var was = shown;
    shown = !!sheet;
    if (sheet && !was) openInLayer(story);
  }

  // A sheet added, or shown again by its class or style: looked at once a frame at most.
  var pending = false;
  function schedule() {
    if (pending) return;
    pending = true;
    requestAnimationFrame(function () { pending = false; check(); });
  }

  check();
  new MutationObserver(schedule).observe(document.documentElement,
    { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style'] });
})();
