# Map boundaries: review note

For whoever reviews the public release (HLD section 5: "Check Indian boundary depiction on the map at all zoom
levels"). Written 29 Nov 2026. **This is a technical note, not legal advice.**

## What the base map does by itself

The map tiles come from OpenFreeMap, built from OpenStreetMap. Its style draws agreed international borders as
solid lines and **disputed areas as dashed de-facto lines** (for example the Line of Control in Jammu and
Kashmir). It does **not** draw India's official boundary. See [1-base-map-kashmir.png](review/1-base-map-kashmir.png).

## What was tried

The tile data labels some lines as "claimed by IN". Drawing agreed borders plus India's claimed lines, and hiding
de-facto lines, left **most of India's northern boundary missing**: Jammu and Kashmir, Ladakh and the northern
border of Arunachal Pradesh. OpenStreetMap marks parts of India's own boundary as disputed without an Indian claim.
See [2-india-claim-attempt-gaps.png](review/2-india-claim-attempt-gaps.png) and
[3-india-claim-attempt-arunachal-missing.png](review/3-india-claim-attempt-arunachal-missing.png). This was not
released.

## What the app does now

**No boundary lines are drawn at all**: no international, disputed or state lines, at any zoom level.
Country and region names, coastlines, rivers and cities remain. See
[4-current-no-boundaries.png](review/4-current-no-boundaries.png). The About page states that boundaries are not
shown and that the map is not an authoritative depiction of borders. Code: `frontend/src/map/boundaries.js`.

## Open questions for the reviewer

1. Is a map with **no boundary lines**, plus the notice, acceptable for a public Indian website?
2. **Place-name labels** in disputed areas still come from OpenStreetMap: for example "Gilgit-Baltistan"
   appears at country zoom. Do any labels need to be hidden or renamed?
3. If an official boundary must be shown, which source? Options: Survey of India boundary data (check its
   licence for web use) drawn on top of the map, or a commercial Indian map provider whose maps follow
   Indian rules.

Until these are answered, keep the site password-protected (`SITE_PASSWORD=on`).
