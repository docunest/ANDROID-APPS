# Car home preview

Clickable, no-login copy of the Car home design (claude.ai design canvas) for the head unit's browser:
https://docunest.github.io/ANDROID-APPS/dock-preview/

`src/*.dc.html` are the canvas screens, copied as they are. `build.mjs` turns them into one page
(fits any screen, links between screens work). Built and published by `ponas-pages.yml`.
Open on the car: `adb shell am start -a android.intent.action.VIEW -d https://docunest.github.io/ANDROID-APPS/dock-preview/`

Also committed as built files, for apps that fetch the raw HTML and render it themselves
(raw.githubusercontent.com serves it as text/plain, so a browser shows the source, not the page):
- https://raw.githubusercontent.com/docunest/ANDROID-APPS/main/dock/tools/preview/dist/index.html
- https://raw.githubusercontent.com/docunest/ANDROID-APPS/main/dock/tools/preview/dist/version.json
Rebuild before each commit: `node dock/tools/preview/build.mjs`.
