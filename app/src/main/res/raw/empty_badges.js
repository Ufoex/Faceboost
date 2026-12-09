// A tab badge Facebook shows with no number in it, hidden until it has one (main view).
// m.facebook.com's tab bar keeps each tab's badges in the page, hidden (class ref-hidden): a red
// disc, its ring and the number, all three under one "hidden" key (data-hidden-ref-key, e.g.
// "feed.pill.jewel.hidden", Home's new-posts pill), the number's text under a "count" key
// (data-markup-text-ref-key, "feed.pill.jewel.count"). Facebook's page sets both from values its
// server sends: every update sets each badge's hidden state again, but a number's text only when
// its own value changed in that update (read in Facebook's script, 2026-12-08). It also empties a
// count while its badge is hidden (Home's, on a tap on Home), so a badge shown again, or drawn
// again, with an unchanged count shows no number: a red blob over Home's icon (the user's phone,
// 2026-12-06). Such a badge says nothing: it's hidden (our own attribute, which Facebook's page
// doesn't read) until its number comes, and shown then. ES5, like the other main-view scripts.
(function () {
  if (window.__astryxEmptyBadges) return;
  window.__astryxEmptyBadges = true;
  var MARK = 'data-astryx-empty-badge';
  var COUNT_KEY = /\.count$/;

  var style = document.createElement('style');
  style.textContent = '[' + MARK + '] { visibility: hidden !important; }';
  (document.head || document.documentElement).appendChild(style);

  // Each tab badge's layers marked while its number is empty, unmarked once it has one.
  function check() {
    var counts = document.querySelectorAll('[role="tab"] [data-markup-text-ref-key]');
    for (var i = 0; i < counts.length; i++) {
      var key = counts[i].getAttribute('data-markup-text-ref-key');
      if (!COUNT_KEY.test(key)) continue;
      var hiddenKey = key.replace(COUNT_KEY, '.hidden');
      var empty = !(counts[i].textContent || '').replace(/\s+/g, '');
      var layers = counts[i].closest('[role="tab"]').querySelectorAll('[data-hidden-ref-key]');
      for (var j = 0; j < layers.length; j++) {
        if (layers[j].getAttribute('data-hidden-ref-key') !== hiddenKey) continue;
        if (empty && !layers[j].hasAttribute(MARK)) layers[j].setAttribute(MARK, '');
        else if (!empty && layers[j].hasAttribute(MARK)) layers[j].removeAttribute(MARK);
      }
    }
  }

  // Once a frame at most, after any change (Facebook's page puts back the attributes it draws,
  // ours included, when it draws a badge again).
  var scheduled = false;
  function schedule() {
    if (scheduled) return;
    scheduled = true;
    requestAnimationFrame(function () { scheduled = false; check(); });
  }
  check();
  new MutationObserver(schedule).observe(document.documentElement, {
    childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['class', MARK]
  });
})();
