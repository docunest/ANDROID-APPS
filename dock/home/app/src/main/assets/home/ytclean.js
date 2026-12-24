/* YouTube's site without the clutter (owner, 2026-12-24): run by VideoWeb.kt on every youtube.com page, then __clean(on).
   Search, lists, channels and videos stay. Old WebView (Chrome 74): no :has(), so shelves are marked by the code below.
   YouTube renames things now and then: a missed name only means that part shows again. */
(function () {
  if (window.__clean) return;
  var H = document.documentElement, GONE = [
    // logo, bottom menu, ⋮ and account, microphone, the start page's big logo and Explore button
    'ytm-home-logo', 'ytm-pivot-bar-renderer', '.mobile-topbar-header ytm-topbar-menu-button-renderer', '.mobile-topbar-header .topbar-menu-button-avatar-button', '.mobile-topbar-header ytm-menu', '.mobile-topbar-header .cc-menu',
    '.ytSearchboxComponentVoiceSearchWrapper', '.search-bar-entry-point-top-image', '.search-bar-entry-point-more-drawer-button', '.search-bar-entry-point-voice-search-button',
    // ads and shops in the lists
    'ad-slot-renderer', 'ytm-promoted-sparkles-web-renderer', 'ytm-promoted-sparkles-text-search-renderer', 'ytm-promoted-video-renderer', 'ytm-companion-slot', 'ytm-companion-ad-renderer', 'ytm-in-feed-ad-layout-renderer',
    'ytm-statement-banner-renderer', 'ytm-brand-video-singleton-renderer', 'ytm-brand-video-shelf-renderer', 'ytm-merch-shelf-renderer', 'ytm-product-list-renderer', '#player-ads',
    // "get the app", "try Premium", "sign in"
    'ytm-app-promo', 'ytm-mealbar-promo-renderer', 'ytm-feed-nudge-renderer', 'ytm-primetime-promo-renderer', '.open-app-button',
    // Shorts
    'ytm-reel-shelf-renderer', 'ytm-shorts-lockup-view-model', '.cc-shorts'];
  var css = GONE.map(function (s) { return 'html.cc ' + s; }).join(',') + '{display:none!important}' +
    'html.cc ytm-app{padding-bottom:0!important}html.cc .mobile-topbar-header{padding-left:12px!important;box-sizing:border-box}html.cc ytm-search-bar-entry-point-view-model{padding-top:4px!important;margin-top:0!important}' +
    'html.cc .search-bar-entry-point-buttons{margin-top:0!important}';
  function put() { if (document.getElementById('cc-css')) return; var s = document.createElement('style'); s.id = 'cc-css'; s.textContent = css; (document.head || H).appendChild(s); }
  /** Shelves that hold nothing but Shorts, cards that hold an ad, and the header's ⋮. */
  function mark() {
    put();
    [].forEach.call(document.querySelectorAll('grid-shelf-view-model,ytm-rich-section-renderer,ytm-rich-shelf-renderer,ytm-rich-item-renderer,ytm-item-section-renderer'), function (e) {
      var ad = e.tagName === 'YTM-RICH-ITEM-RENDERER' && e.querySelector('ad-slot-renderer');
      var sh = e.querySelector('ytm-shorts-lockup-view-model,ytm-reel-shelf-renderer');
      var other = sh && e.querySelector('ytm-video-with-context-renderer,ytm-compact-video-renderer,yt-lockup-view-model,ytm-compact-playlist-renderer,ytm-compact-channel-renderer');
      e.classList.toggle('cc-shorts', !!(ad || (sh && !other)));
    });
    [].forEach.call(document.querySelectorAll('.mobile-topbar-header button'), function (b) {
      if (/^(menu|more|account|sign in|more options|search with your voice)/i.test(b.getAttribute('aria-label') || '')) b.classList.add('cc-menu');
    });
  }
  var due = 0;
  function soon() { if (!due) due = setTimeout(function () { due = 0; if (H.classList.contains('cc')) mark(); }, 250); }
  window.__clean = function (on) { H.classList.toggle('cc', !!on); if (on) mark(); };
  new MutationObserver(soon).observe(H, { childList: true, subtree: true });
})();
