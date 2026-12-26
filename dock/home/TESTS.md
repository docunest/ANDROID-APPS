# Car home: Tests and tools

The **Tests and tools** page (Apps → Tests and tools, or Settings → Tests and tools) is the one place for every probe,
experiment and tool screen on the head unit (owner, 2026-12-26).

- **Tests** (`app/src/main/assets/tests.json`, run by `core/Tests.kt`): each records for a few minutes. It collects Car home log
  lines of its tags, root commands at the start, every few seconds and at the end, and logcat lines. Then it saves the data on
  the unit (`files/core/tests/<time>-<id>.txt`, last 60) and sends it to MapPal. The page only shows "recorded, sent".
  There is **no write-up on the unit**: the owner asks a Claude session to read the results.
- **Run all** starts every test that only watches, all at once (about 4 min). Tests with `"active": true` change something
  (reboot, Bluetooth kick) and only run on their own button.
- **Switches** (`core/Switches.kt`): boot report, slow waits, boot timeline, bootchart, CPU/memory alerts, Waze auto start
  (`core/AutoDrive.kt`), early Waze start, Claude staying open. Boot switches work from the next power-on.
- **Tool screens**: GPS doctor, GPS fix report, Wi-Fi doctor, network dashboard, offline map data, iDrive test, debug log,
  background part, Car modes, running apps, updates.

## Reading results (for Claude sessions)

MapPal logs API (`/api/dock/logs`, token `DEFAULT_DOCK_TOKEN` from `MapPal/lib/dock/auth.ts`; never print it):

- `?tag=TEST`: one line per run: `<id> started`, `<id> done: <KB> in <n> TESTDATA lines · <file>`, switch changes.
- `?tag=TESTDATA&q=<file>`: the data, in parts `<id> <file> i/n` followed by the text. Join the parts in order. The first lines
  name the test, the Car home version, the uptime and **the question to answer**.

## Rule for chats

**Every new probe or experiment becomes a test or a switch here, or an update of an existing one. It is not a one-off remote
command.** Add or change an entry in `tests.json` (no Kotlin needed for root commands, log tags and logcat patterns). Add a
switch in `Switches.kt` for anything that turns a feature on or off. Then build and release Car home as usual. Fields are
described in the `_readme` at the top of `tests.json`.
