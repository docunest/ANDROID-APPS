# Explore: who uses it and how (owner, 2026-12-29)

The owner tried Explore: the results were good, the screen wasn't. Browsing the map for shops hid the route, and the
list took so much room the map was too small to use. These stories decide the layout (`assets/home/explore.js`, `lay`).

| # | Who, when | What they need | Layout that serves it |
|---|---|---|---|
| 1 | Driver, low on diesel or needs a toilet, driving | The nearest open one on the way, one tap to drive. No reading. | **Peek** (default): map with the route, the best 2 (3 when wide) at its foot. Tap = details + Drive. |
| 2 | Partner, browsing shops or snacks around the destination | A big map they can move. The route stays visible. The list follows the map. | **Peek** while panning. In the narrow column, moving the map folds the list back to the peek. |
| 3 | Parked, planning: "what's here, open or not" | The whole list, folded groups (unknown hours, closed, other side). | **List**: beside the map when wide, under it when narrow. "▾ Map" goes back. |
| 4 | Somebody wants only the map (spotting the next village, parking) | No cards at all. | **Map**: "▾" in the peek hides it. "☰" brings it back. |
| 5 | A place is chosen | Where it is next to the route, hours, Drive. | **Sel**: the slim bar over the map; filters hidden; ◀ goes back to the layout it came from. |

Always: the route (Waze's or our backup navigation's) is drawn under the places, the destination has a 🏁, and the kind
filter floats over the map, so it's in reach in every layout.
