# Xtream test

A small local page for finding out what an Xtream server really sends, and which versions of each video it has.
It is a test tool for the Mac, not an app for any device. The player for daily use is Reelbox (`../..`).

```bash
npm install
npm start        # http://localhost:8099, sign in on the page
npm test
```

- **What I get**: account limits, list sizes, which fields are filled in, and the quality/language labels in names.
- **Movies / Series / Live**: entries of the same title grouped together. Panels have no "versions" field, so they
  are matched by TMDB id, else by name and year (`versions.mjs`).
- **Versions listed by the server**: filmai.in adds a non-standard `versions` list (`file_id`, `lang`, `voice`,
  `quality`, `size_bytes`) to `get_vod_info` and to each episode. After **Check**, the page
  marks the one Xtream plays. With the Stremio add-on address given at sign-in, each version has its own Play button.

### filmai.in: how to play a chosen version (found 2026-12-22)

- **Xtream** always plays one version, picked by the account's language and quality setting at filmai.in/apps.
  Link options such as `file_id` or `lang` change nothing.
- **Its Stremio add-on** gives a separate link per version. The personal address (keep it secret, like a password) is
  at filmai.in/apps under Nuvio: `https://filmai.in/stremio/<key>/manifest.json`.
  `/stream/movie/id-<Xtream stream_id>.json` lists the versions, each link carrying the same `file_id` as in Xtream.
  Episodes: `/stream/series/id-<series_id>-<season>-<episode>.json`.
- Its version links answer 403 `notallowed` to the client name `Reelbox`, so this tool passes on the real browser's headers.
- **No backend needed for a web app** (tested from another origin): the add-on's catalog, search and version lists send
  `Access-Control-Allow-Origin: *`, and the version links play in a `<video>` tag. Blocked from other websites:
  `player_api.php` and reading video bytes with `fetch` (so no offline downloads in a plain web app).
- Its Kodi plugin (1.0.2) has no version choice: it plays the normal Xtream links.
- The first play of a file, also through this tool's Play, VLC and Check, can cost points or count toward the VIP daily
  limit. Browsing titles and version lists opens no files.

- **Check**: reads the real resolution, codec, HDR, audio languages, subtitles and size from the file
  (`probe.mjs`, MediaInfo) and points out where the name is wrong.
- **Play** uses the browser; **VLC** opens the stream in VLC, which plays every format.
- **Raw** shows everything the server sent for one entry. **Save report** downloads the findings without the login.

The login and the add-on address stay in memory and are never written to disk. The server listens on this computer only. **VLC** passes the
stream address, which contains the login or add-on key, to VLC, and VLC may keep it in its recent items.

Checking uses the account's stream connection, one file at a time. If a server only answers known players, start with
`USER_AGENT="..." npm start`.
