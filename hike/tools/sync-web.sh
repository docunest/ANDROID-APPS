#!/bin/sh
# The page lives in MapPal (public/hike) and is served there as /hike; the APK carries a copy. Run after every change there.
cd "$(dirname "$0")/.." && SRC="${1:-../../MapPal/public/hike}" && rsync -a --delete --exclude sw.js "$SRC/" app/src/main/assets/hike/ && du -sh app/src/main/assets/hike
