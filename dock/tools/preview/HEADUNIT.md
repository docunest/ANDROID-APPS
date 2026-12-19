# Car home preview on the head unit: instructions for the Dock session

Goal: show the Car home design full screen on the KSW head unit, always the latest version, with no login.

## Where it lives (public, no auth, no tokens)
- Page: https://docunest.github.io/ANDROID-APPS/dock-preview/  (one self-contained HTML file; fonts from Google Fonts, everything else inline)
- Version: https://docunest.github.io/ANDROID-APPS/dock-preview/version.json → `{"hash":"…","built":"…"}`
- Source: `dock/tools/preview/` on branch `main` of docunest/ANDROID-APPS. The design session always pushes to `main`; `ponas-pages.yml` rebuilds the page (~2 min after a push).
- The page fits itself to any screen (built for 1920×720) and its buttons switch screens.

## What the Dock app should do
1. A full-screen activity with a WebView (JavaScript on, DOM storage on, no zoom, immersive mode).
2. Load the page URL with a cache-buster: `…/dock-preview/?t=<now>`.
3. Every 5 s fetch `version.json?t=<now>` (plain HTTP GET, `Cache-Control: no-cache`). If `hash` differs from the last one, reload the WebView with a new `?t=`. Keep showing the old page while offline.
4. Optional: also save the last good HTML to a file, so it opens offline after a cold start.
5. Put it behind a launcher entry or a dock menu item ("Car home preview"). Don't make it the HOME activity yet.

## No auth
Everything above is public on GitHub Pages: no sign-in, no Google account, no token, no headers. Don't add any.

## Quick test without an app update (ADB)
    adb shell am start -a android.intent.action.VIEW -d "https://docunest.github.io/ANDROID-APPS/dock-preview/"
