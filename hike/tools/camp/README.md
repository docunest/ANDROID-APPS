How the campsite map (MapPal `public/hike/data/camp`) was made, for Camping El Pino:
1. `sat.py`: IGN aerial tiles (z19). OSM: `api/0.6/map.json` of the box → `osmapi.json`; the campsite's outline → `bound.json`.
2. `seg.py`: pitches cut out of the campsite's published plan by colour; `ocr.py`: their numbers.
3. `fit.py`: landmarks seen on both the plan and the aerial (pool, huts, junctions); a thin-plate spline lays one on the other (2-8 m).
4. `build.py`: everything to lon/lat → `camp.json`, `sat.jpg`, and `chk.jpg` to look at. `nature.py WORK DATA`: the species list.
The working files (plan, tiles) are not kept here: the plan belongs to the campsite.
