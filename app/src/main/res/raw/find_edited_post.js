// Messages layer: the post Edit photos (edit_post_photos.js) was pressed for, found on the user's
// desktop profile and its Edit post opened, where its photos can be added and removed. The profile
// comes with the post's first line after #astryx-edit= (the mobile site never gives the post's id):
// the profile is scrolled down, loading older posts, until a post shows that line, which is then
// scrolled to, its ⋯ menu opened (its menu button: "Actions for this post by <name>", read on the
// emulator 2026-12-02) and its "Edit post" pressed (an English label: in another language the menu
// stays open, for the user to press it). Not found within
// SCROLLS screens, the profile stays as it is. The marker is taken off the address at once, so a
// reload or Back doesn't do it again. ES5, like the PiP scripts.
(function () {
  var MARK = '#astryx-edit=';
  if (location.hash.indexOf(MARK) !== 0 || window.__astryxFindingPost) return;
  window.__astryxFindingPost = true;
  var line = '';
  try { line = decodeURIComponent(location.hash.slice(MARK.length)); } catch (e) { return; }
  history.replaceState(history.state, '', location.pathname + location.search);
  var STEP_MS = window.__astryxFindPostStepMs || 1200; // tests shorten it
  var SCROLLS = 40;
  var MENU_MS = 5000;
  // Compared without line breaks or runs of spaces (the desktop site wraps the text its own way).
  function flat(text) { return (text || '').replace(/\s+/g, ' ').trim(); }
  var wanted = flat(line);
  if (!wanted) return;

  function findPost() {
    var posts = document.querySelectorAll('[role="article"], [aria-posinset]');
    for (var i = 0; i < posts.length; i++) {
      if (flat(posts[i].innerText).indexOf(wanted) >= 0) return posts[i];
    }
    return null;
  }

  function openEdit(post) {
    post.scrollIntoView({ block: 'center' });
    // Its ⋯ ("Actions for this post by <name>"): the post's menu button, in any language.
    var menu = post.querySelector('[role="button"][aria-haspopup="menu"]');
    if (!menu) return;
    menu.click();
    var started = Date.now();
    (function pressEdit() {
      var items = document.querySelectorAll('[role="menuitem"]');
      for (var i = 0; i < items.length; i++) {
        if (flat(items[i].innerText) === 'Edit post') { items[i].click(); return; }
      }
      if (Date.now() - started < MENU_MS) setTimeout(pressEdit, 200);
    })();
  }

  var scrolls = 0;
  (function look() {
    var post = findPost();
    if (post) { openEdit(post); return; }
    if (scrolls++ >= SCROLLS) return;
    window.scrollBy(0, window.innerHeight * 2);
    setTimeout(look, STEP_MS);
  })();
})();
