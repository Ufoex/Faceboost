// Facebook's tab bar (Home, Friends, Messages...) on a group's, a profile's or a Page's screen (main
// view, mobile site). m.facebook.com draws those as screens of their own, with their own top bar
// (Back, the name, its buttons) and no tab bar, opened from a notification or as a link alike (read
// on the emulator, 2026-12-08; a profile and a Page have their sections' tabs instead: Posts,
// About, Photos, Reels). The tabs there can't be Facebook's own (a tab's tap is an action of the
// screen it was drawn for), so this script keeps a copy of the tab bar from the pages that have one
// (each tab's key, its icon and their order) and, on such a screen, draws it just below its top
// bar: each tab a link to its page, loaded in full, and no badges (a copy's numbers would only go
// stale). ES5, like the other main-view scripts.
(function () {
  if (window.__astryxTabBarCopy) return;
  window.__astryxTabBarCopy = true;
  if (location.hostname !== 'm.facebook.com') return;

  var STORE = 'astryxTabBar';
  var BAR_ID = 'astryx-tab-bar-copy';
  var PAD = 'data-astryx-tab-pad';
  // A tab's page by its key, the first word of its aria-label ("notifications, 3 new, 4 of 5"),
  // English whatever Facebook's language. A tab whose key isn't here is left out of the copy.
  var PAGES = {
    feed: '/', friends: '/friends/', messages: '/messages/', notifications: '/notifications/',
    marketplace: '/marketplace/', menu: '/bookmarks/', bookmarks: '/bookmarks/', video: '/watch/',
    watch: '/watch/', groups: '/groups/', profile: '/profile.php', dating: '/dating/', gaming: '/gaming/'
  };

  var style = document.createElement('style');
  (document.head || document.documentElement).appendChild(style);

  function tabKey(tab) {
    return (tab.getAttribute('aria-label') || '').split(',')[0].toLowerCase().replace(/[^a-z_]/g, '');
  }

  // The tab's icon: its first glyph outside the badges (a badge's number is under a "hidden" key).
  function tabIcon(tab) {
    var spans = tab.querySelectorAll('span');
    for (var i = 0; i < spans.length; i++) {
      if ((spans[i].textContent || '').trim() && !spans[i].closest('[data-hidden-ref-key]')) return spans[i];
    }
    return null;
  }

  // Facebook's tab bar: the tab list with Home in it (a profile's or a Page's sections are a tab
  // list too).
  function mainTabBar() {
    var tabs = document.querySelectorAll('[role="tablist"] [role="tab"][aria-label]');
    for (var i = 0; i < tabs.length; i++) {
      if (tabKey(tabs[i]) === 'feed') return tabs[i].closest('[role="tablist"]');
    }
    return null;
  }

  // A group's screen (/groups/<id>/...), or a profile's or a Page's: its own address
  // (/profile.php?id=..., /people/<name>/<id>/, /<name>/) and its sections' tabs. Search results
  // (/search_results/) have a tab list too, without the main one: not a profile.
  function wantsCopy() {
    var path = location.pathname;
    if (/^\/groups\/[^/]+/.test(path)) return true;
    return /^\/(profile\.php|people\/[^/]+\/[^/]+\/?|[^/]+\/?)$/.test(path) && !/^\/search/.test(path) &&
      !!document.querySelector('[role="tablist"] [role="tab"]');
  }

  function saved() {
    try { return JSON.parse(localStorage.getItem(STORE)); } catch (e) { return null; }
  }

  // Facebook's tab bar as drawn, kept. A selected tab shows another glyph (Home's filled house,
  // blue): its plain one is kept from a page where it wasn't selected, else the selected one is.
  function remember(list) {
    var tabs = [].slice.call(list.querySelectorAll('[role="tab"][aria-label]'));
    tabs.sort(function (a, b) { return a.getBoundingClientRect().left - b.getBoundingClientRect().left; });
    var old = saved() || {};
    var oldGlyphs = {};
    (old.tabs || []).forEach(function (t) { if (t.plain) oldGlyphs[t.key] = t.glyph; });
    // The tabs' height: the list's box can be taller (94 px on Notifications, its tabs 50).
    var height = Math.max.apply(null, [0].concat(tabs.map(function (t) { return Math.round(t.getBoundingClientRect().height); })));
    var bar = { height: height || old.height || 50, tabs: [] };
    tabs.forEach(function (tab) {
      var key = tabKey(tab);
      var icon = tabIcon(tab);
      if (!PAGES[key] || !icon) return;
      var selected = tab.getAttribute('aria-selected') === 'true';
      if (!selected && !bar.color) {
        var css = getComputedStyle(icon);
        bar.color = css.color;
        bar.font = css.fontFamily;
        bar.size = css.fontSize;
      }
      var glyph = selected ? (oldGlyphs[key] || icon.textContent) : icon.textContent;
      bar.tabs.push({ key: key, glyph: glyph, plain: !selected || !!oldGlyphs[key] });
    });
    if (bar.tabs.length < 2) return;
    bar.color = bar.color || old.color;
    bar.font = bar.font || old.font;
    bar.size = bar.size || old.size;
    var json = JSON.stringify(bar);
    if (json !== localStorage.getItem(STORE)) localStorage.setItem(STORE, json);
  }

  // The screen's fixed top bar (Back, the group's name, its buttons), found from its Back button
  // (scripts.js, as for its Settings gear): not by what's at the top of the screen, which is
  // Facebook's dimming layer while a sheet (the group's ⋯) is open.
  // Kept while it's on the page: finding it reads every span, and the page changes on every frame
  // while it scrolls.
  var header = null;
  function topBar() {
    if (header && header.isConnected && header.getClientRects().length) return header;
    header = null;
    var el = window.__astryxPageTopBar && window.__astryxPageTopBar();
    for (; el && el !== document.body; el = el.parentElement) {
      if (getComputedStyle(el).position === 'fixed') return (header = el);
    }
    return null;
  }

  // The page's list below the top bar, moved down by the copy's height. Facebook writes the list's
  // inline padding (the top bar's height) itself, so the copy's room is added by a rule of ours.
  function padList(screenBar, height) {
    var lists = screenBar.parentNode.querySelectorAll(':scope > [data-type="vscroller"]');
    var rules = [];
    for (var i = 0; i < lists.length; i++) {
      var own = parseFloat(lists[i].style.paddingTop) || 0;
      var pad = String(Math.round(own + height));
      if (lists[i].getAttribute(PAD) !== pad) lists[i].setAttribute(PAD, pad);
      rules.push('[' + PAD + '="' + pad + '"] { padding-top: ' + pad + 'px !important; }');
    }
    var css = rules.join('\n');
    if (style.textContent !== css) style.textContent = css;
  }

  function remove() {
    var bar = document.getElementById(BAR_ID);
    if (bar) bar.remove();
    var padded = document.querySelectorAll('[' + PAD + ']');
    for (var i = 0; i < padded.length; i++) padded[i].removeAttribute(PAD);
    if (style.textContent) style.textContent = '';
  }

  // "rgb(r, g, b)" at [alpha], for the line under the bar.
  function faded(color, alpha) {
    var m = /^rgba?\((\d+),\s*(\d+),\s*(\d+)/.exec(color || '');
    return m ? 'rgba(' + m[1] + ', ' + m[2] + ', ' + m[3] + ', ' + alpha + ')' : 'rgba(0, 0, 0, ' + alpha + ')';
  }

  function build(copy) {
    var bar = document.createElement('div');
    bar.id = BAR_ID;
    bar.setAttribute('role', 'navigation');
    var background = (document.querySelector('meta[name="theme-color"]') || {}).content || '#ffffff';
    // Next to the group's bar, in Facebook's screen box, which takes no touches itself
    // (pointer-events: none, inherited): a tap went through to the post under the copy.
    // z-index 1 and placed right after the group's bar: Facebook's sheets and their dimming,
    // later in the box at the same z-index, are drawn over it.
    bar.setAttribute('style', 'position: fixed; left: 0; width: 100%; height: ' + copy.height + 'px;' +
      ' display: flex; direction: ltr; z-index: 1; box-sizing: border-box; pointer-events: auto; background: ' + background + ';' +
      ' border-bottom: 1px solid ' + faded(copy.color, 0.2) + ';');
    copy.tabs.forEach(function (t) {
      var a = document.createElement('a');
      a.href = PAGES[t.key];
      a.setAttribute('aria-label', t.key);
      a.setAttribute('data-astryx-tab', t.key);
      a.setAttribute('style', 'flex: 1; display: flex; align-items: center; justify-content: center;' +
        ' text-decoration: none; -webkit-tap-highlight-color: transparent;');
      var icon = document.createElement('span');
      icon.textContent = t.glyph;
      icon.setAttribute('style', 'font-family: ' + copy.font + '; font-size: ' + copy.size + ';' +
        ' color: ' + copy.color + '; line-height: 1;');
      a.appendChild(icon);
      bar.appendChild(a);
    });
    return bar;
  }

  var remembered = 0;
  function update() {
    var list = mainTabBar();
    if (list) {
      // Read once a second at most: the feed changes on every frame while it scrolls.
      var now = Date.now();
      if (now - remembered >= 1000) {
        remembered = now;
        remember(list);
      }
      remove();
      return;
    }
    var copy = saved();
    var screenBar = copy && copy.tabs && wantsCopy() && topBar();
    if (!screenBar) {
      remove();
      return;
    }
    var bar = document.getElementById(BAR_ID);
    if (!bar || bar.parentNode !== screenBar.parentNode) {
      if (bar) bar.remove();
      bar = build(copy);
      screenBar.parentNode.insertBefore(bar, screenBar.nextSibling);
    }
    var top = Math.round(screenBar.getBoundingClientRect().bottom) + 'px';
    if (bar.style.top !== top) bar.style.top = top;
    padList(screenBar, copy.height);
  }

  // A touch on the copy is the copy's. m.facebook.com handles every touch itself and cancels the
  // browser's click (a tap on a tab's link opened nothing): the copy's touches are taken first,
  // kept from Facebook's page, and a tab's tap (or click) opens its page. Started by the tap, the
  // load is a page Back comes back to.
  function inBar(e) {
    return e.target && e.target.closest ? e.target.closest('#' + BAR_ID) : null;
  }
  ['touchstart', 'touchmove', 'pointerdown', 'pointermove', 'pointerup', 'mousedown', 'mouseup'].forEach(function (type) {
    window.addEventListener(type, function (e) { if (inBar(e)) e.stopImmediatePropagation(); }, true);
  });
  // The tab is the one under the finger: Facebook's stylesheet takes touches off links and spans
  // (pointer-events: none), so the touch's target is the bar itself.
  function open(e) {
    var bar = inBar(e);
    if (!bar) return;
    e.stopImmediatePropagation();
    e.preventDefault();
    var point = e.changedTouches ? e.changedTouches[0] : e;
    var tabs = bar.querySelectorAll('[data-astryx-tab]');
    for (var i = 0; i < tabs.length; i++) {
      var box = tabs[i].getBoundingClientRect();
      if (point.clientX >= box.left && point.clientX < box.right) {
        location.href = tabs[i].href;
        return;
      }
    }
  }
  window.addEventListener('touchend', open, true);
  window.addEventListener('click', open, true);

  // Once a frame at most, after any change to the page (a new screen comes in-page).
  var scheduled = false;
  function schedule() {
    if (scheduled) return;
    scheduled = true;
    requestAnimationFrame(function () { scheduled = false; update(); });
  }
  update();
  new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
  window.addEventListener('popstate', schedule);
})();
