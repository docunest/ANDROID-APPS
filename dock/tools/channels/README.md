# The channel list behind Car home's Podcasts and Channels

Makes `dock/home/app/src/main/assets/home/channels.json`: `known` (handles let through in podcasts), `pick` (by topic, for the Channels tab).

- Source 1: Wikidata (open data): channels with 100 k+ subscribers, or 15 k+ and started before 2017 (`merge.py` reads its CSV exports).
- Source 2: names from DeepSeek by topic (`more.py`, `pods.py`). They count as `known`: a handle that also turns up in YouTube's results exists.
- `pick` is made in `rec/` (owner, 2026-12-24: who recommends a channel says more than its subscribers), in this order:
  `hn.py` (videos Hacker News readers voted up), `lists.py` (channels linked in the articles of `urls.txt`, then `urls2.txt`), `oe.py` and `ids.py`
  (their channels, by YouTube's public oEmbed and feeds), `comb.py` (all that is known about each), `judge.py` (DeepSeek: topic, quality, or out),
  `final.py` (drops weak and dead ones, ranks, writes the list). Scripts go on where they stopped: run again until nothing is left.
- `verify.py` and MapPal's `/api/dock/channels` ask for subscribers and age; that needs the YouTube Data API allowed for the Google key.
- `cls.py`, `build.py`, `strict.py`: the first list, from Wikidata only.
