# ANDROID-APPS

One folder per app; each has its own README (and rules where needed):

- `dock/`: car head-unit dock app. **Every probe or experiment on the head unit is a test or switch on Car home's Tests
  page** (new or updated entry, never a one-off remote command): see `dock/home/TESTS.md`.
  Films from filmai.in ("FI") are part of Car home, under Video:
  `dock/home/app/src/main/java/com/docunest/dock/home/fi/README.md`. Not a separate app.
- `reelbox/`: Xtream video player. Web app (GitHub Pages), native app for Expo Go in
  `reelbox/native/` (shares `reelbox/src/lib`; see `reelbox/native/AGENTS.md`), Capacitor Android,
  Samsung Tizen. Its backend is `apps/api` in `docunest/monorepo`. See `reelbox/README.md`.
- `camper/`: camper Z1 wall screen (climate, diesel heater, Victron). Backend `/api/camper/*` in
  MapPal. See `camper/README.md`.
- `hike/`: Žygis, the Z1 as a kid's offline trail map (owner-approved second app on the Z1, pauses `camper/`).
  Page and API in MapPal (`public/hike`, `domains/hike`). See `hike/README.md`.
- `ponas/`: kid-tablet launcher plus HTML/JS games. **Before touching anything in `ponas/`,
  read `ponas/CLAUDE.md`.** To add or change a game, use the `ponas-game` skill
  (`.claude/skills/ponas-game/`). Game changes only touch `ponas/games/<id>/` and never need a
  new APK.

Don't change one app's files while working on another.

## HARD RULES for all docunest apps (owner, 2026-11-20)

**Load the `docunest-hosting` skill before any work here**
(`.claude/skills/docunest-hosting/SKILL.md`, canonical copy in `docunest/claude`)
and follow it. Don't ask the owner to restate it. In short:

- **Shared hosting:** one repo (`docunest/monorepo`), one Next.js app, one
  Vercel project (MapPal's), one Supabase DB, one set of keys. Each app is a
  DDD domain (`domains/<app>`, `<app>_*` tables) that never imports or touches
  another. No new repo, project, DB, login system or framework.
- **One app per device:** phones use the one web app. The car, kid tablet,
  camper screen and projector each have one app. iPhone native only after a
  feasibility check.
- **Upkeep:** if `upkeep.json` is older than 24 h, audit deps, patch security
  issues, test, merge and deploy without asking.
- **Personal-use security:** trusted devices, name-handle users with a
  switcher, a token per agent/MCP, no secrets in git, RLS on.
- **Access:** Claude issues tokens and login links itself through the app
  (MapPal connector: `issue_login_link`, `issue_agent_token`) and gives the
  owner the clickable link. Never ask the owner to paste a token anywhere.
- **Reporting:** results in simple words. Merge and deploy once refined and
  proven. Every build ends with ONE sentence: done or not, plus the clickable
  URL or APK version. Questions go first, never buried.
