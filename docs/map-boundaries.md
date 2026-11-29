# Map boundaries: review note

For whoever reviews the public release (HLD section 5). Updated 29 Nov 2026. **Technical note, not legal advice.**

## Government of India position (checked 29 Nov 2026)

- **Reference data:** for political maps of India at any scale, "Survey of India (SoI) published maps or SoI digital
  boundary data" are the reference: Department of Science & Technology, *Guidelines for acquiring and producing
  Geospatial Data and Geospatial Data Services including Maps*, 15 Feb 2021
  ([DST](https://dst.gov.in/sites/default/files/Final%20Approved%20Guidelines%20on%20Geospatial%20Data.pdf)).
- **Law:** SoI's [public awareness page](https://surveyofindia.gov.in/pages/public-awareness) points to the Criminal
  Law (Amendment) Act, 1990 on wrong depiction of India's external boundary.
- **Latest political map:** the November 2019 edition with the Union Territories of Jammu and Kashmir and Ladakh
  (28 states and 8 UTs since January 2020).
- **Data used:** SoI "International Boundary Vector data (Outline of India)", generalized at 1:16,000,000, file dated
  13 Feb 2026, from [Outline Maps of India](https://surveyofindia.gov.in/pages/outline-maps-of-india).
- **Permission:** SoI's [copyright policy](https://surveyofindia.gov.in/pages/copyright-policy) prohibits
  reproduction "in whole or part without written permission of Survey of India in any format or media" and requires
  the credit "Source: Survey of India, Government of India". Some third-party sites call the data free for website
  use; SoI's own policy is stricter and is what this project follows.

## What the app does

1. **The base map's own boundary lines are always hidden.** OpenFreeMap/OpenStreetMap draws de-facto lines in
   disputed areas, not India's official boundary, and its data cannot draw the official boundary (D-020; screenshots
   [1](review/1-base-map-kashmir.png), [2](review/2-india-claim-attempt-gaps.png),
   [3](review/3-india-claim-attempt-arunachal-missing.png)).
2. **India's boundary is drawn from SoI's data** when the file is deployed (`SOI_BOUNDARY=on`):
   `deploy/fetch-soi-boundary.sh` downloads it from SoI, reprojects it to WGS84 and simplifies it to about 250 m
   (far below the data's own 1:16m generalization). It is shown up to zoom 8 (regional), not at city level, so it
   does not suggest precision the data does not have. The map credits "Boundary: Source: Survey of India,
   Government of India". Checked on 29 Nov 2026: the full outline of India as in the official map, including Jammu
   and Kashmir and Ladakh (with the areas under Pakistani and Chinese occupation) and Arunachal Pradesh.
3. **Region labels using Pakistan's administrative names** inside India's official boundary are hidden
   ("Azad Kashmir", "Gilgit-Baltistan" and variants). Indian state and UT labels remain.
4. **Without the file** (`SOI_BOUNDARY=off`, the default) no boundary lines are drawn at all, and the About page
   says the map is not an authoritative depiction of boundaries ([4](review/4-current-no-boundaries.png)).

The SoI file and screenshots of it are **not stored in Git** (the repository is public; that would be reproduction).
Run `bash deploy/fetch-soi-boundary.sh` locally to see it.

## Before turning it on for the public site

1. **Send the permission request to Survey of India** (email 6 in `docs/outreach/provider-emails.md`).
2. Ask the legal reviewer:
   - Is the SoI outline (with the notice and credit) sufficient, or must state boundaries also be shown?
   - Are other base-map labels in or near the boundary acceptable?
   - For a commercial product: is SoI's larger-scale data (for example 1:1M, paid) needed for detailed zoom levels?
3. Then set `SOI_BOUNDARY=on` and `SITE_PASSWORD=off` in the server's `.env` and run `deploy/update.sh`.
