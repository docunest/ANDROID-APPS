# The channel list behind Car home's Podcasts and Channels

Makes `dock/home/app/src/main/assets/home/channels.json`: `known` (handles let through in podcasts), `pick` (by topic, for the Channels tab).

- Source 1: Wikidata (open data): channels with 100 k+ subscribers, or 15 k+ and started before 2017 (`merge.py` reads its CSV exports).
- Source 2: names from DeepSeek by topic (`more.py`, `pods.py` → `more.json`). They only count as `known`: a handle that also turns up in
  YouTube's results exists. They join `pick` once subscribers and age are confirmed (`wdh.py` from Wikidata, or `POST /api/dock/channels`
  on MapPal, which needs the YouTube Data API allowed for the Google key) → `verified.json`.
- `cls.py` sorts by topic, `build.py` writes the list, `strict.py` drops news, advertising and non-English ones.
