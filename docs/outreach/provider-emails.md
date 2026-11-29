# Data provider outreach

Goal: find out whether a public, ad-supported AeroTrack India can afford licensed live data, and get the
answer in writing before building anything commercial. Send these drafts, log replies in the tracker, then
compare quotes with the checklist at the end.

**Before sending, fill in every `[bracket]`.** Send from an address you will keep, and attach a screenshot of the
map (synthetic mode is fine) so they can see the product. Do not overstate the traffic: these are planning
figures, and asking for tiered pricing is normal.

## Tracker

| # | Provider | Ask | Where to send | Sent | Reply | Price / terms |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | Flightradar24 | Commercial quote | "Get started" form on [Commercial services](https://www.flightradar24.com/commercial-services) (data services) | | | |
| 2 | FlightAware | Commercial quote | "Contact us" on [Firehose](https://flightaware.com/commercial/firehose) | | | |
| 3 | ADS-B Exchange (JETNET) | Commercial quote | [Contact page](https://www.adsbexchange.com/contact/) or [Enterprise API](https://adsbexchange.com/products/enterprise-api) demo form | | | |
| 4 | adsb.lol | Terms clarification | Official contact listed at [adsb.lol](https://www.adsb.lol) or its [GitHub](https://github.com/adsblol/api) | | | |
| 5 | airplanes.live | Non-commercial access | contact@airplanes.live (given in their API's own error message) | | | |
| 6 | Survey of India | Permission to show India's boundary | helpdesk.soi@gov.in (on surveyofindia.gov.in) | | | |
| opt | AirNav Radar | Commercial quote (comparison) | "Contact sales" on [API services](https://www.airnavradar.com/api/services) | | | |

Contact routes were checked on 29 Nov 2026; confirm them on each site before sending.

## Shared facts (used in emails 1 to 3)

Keep these consistent across emails so the quotes are comparable.

- **Product:** public flight-tracking website focused on India: live map, aircraft details, search.
- **Region:** India and approaches, roughly 6°N to 37°N and 68°E to 98°E.
- **Data needed:** live aircraft positions (ICAO24, callsign, position, altitude, speed, track), updated every
  1 to 5 seconds. Later, optionally: origin, destination and scheduled times for flights.
- **Use:** shown on our own website and mobile web. Free tier with ads; possibly a paid tier (no ads, alerts,
  history). No resale, no public API, no redistribution of raw data.
- **Storage:** live state in memory; possibly 7 to 30 days of sampled history for playback.
- **Planning scenarios:** A (launch) up to 5,000 monthly users, about 300 at peak; B (growth) up to 50,000
  monthly users, about 2,000 at peak; C up to 250,000 monthly users.
- **Status:** working prototype on simulated data; no commercial launch until data rights are signed.

---

## 1. Flightradar24

**Subject:** Data licence enquiry: live positions over India for a public, ad-supported website

Hello,

I'm building AeroTrack India, a flight-tracking website focused on Indian airspace. The prototype (live map,
search and aircraft details) runs on simulated data today, and I'd like to license live data before any
public launch.

What we need:
- Live aircraft positions over India (roughly 6–37°N, 68–98°E): ICAO24, callsign, position, altitude, speed
  and track, refreshed every 1–5 seconds.
- Later, optionally, origin, destination and schedule information for flights.

How we'd use it: displayed on our own public website, with a free ad-supported tier and possibly a paid tier.
No resale, no public API and no redistribution of raw data. We may keep 7–30 days of sampled history for
playback.

Could you tell me:
1. Which product fits (API subscription or a data services agreement), and whether its licence permits public
   display on an ad-supported website.
2. Pricing for these scenarios: A) up to 5,000 monthly users, B) up to 50,000, C) up to 250,000.
3. Attribution requirements, and limits on caching and storing history.
4. Coverage and typical latency over India, and whether a trial or sample is available.
5. Minimum contract term, and whether there is early-stage or startup pricing.

A screenshot of the prototype is attached. Happy to talk if that is easier.

Thank you,
[Your name]
[Project or company name, city, India]
[Email] · [Phone, optional] · [Website or GitHub, optional]

---

## 2. FlightAware

**Subject:** Firehose / AeroAPI: licensing for a public flight-tracking website covering India

Hello,

I'm developing AeroTrack India, a public flight-tracking website for Indian airspace. The prototype runs on
simulated data, and I'm evaluating licensed data sources before launch.

We need live positions for aircraft over India (about 6–37°N, 68–98°E), refreshed every few seconds, to show
on our own website. Later we may add flight details (origin, destination, schedule) when a user selects an
aircraft. The site would have a free, ad-supported tier and possibly a paid tier. No resale, no public API and
no redistribution of raw data.

Could you advise:
1. Whether Firehose (with a regional filter for India) or AeroAPI Premium is the right fit for a live map, and
   whether the licence covers business-to-consumer public display with advertising.
2. Fixed-price or per-query pricing for: A) up to 5,000 monthly users, B) up to 50,000, C) up to 250,000.
   For AeroAPI, I'd estimate per-flight lookups at roughly 1–3 per user session.
3. Whether we may store 7–30 days of sampled positions for playback, and the attribution requirements.
4. Coverage and latency over India, and whether a real-time trial is possible.
5. Contract term, and any startup pricing.

A screenshot is attached. I'd be glad to set up a call.

Thank you,
[Your name]
[Project or company name, city, India]
[Email] · [Phone, optional]

---

## 3. ADS-B Exchange (JETNET)

**Subject:** Commercial data licence: live positions over India for a public website

Hello,

I'm building AeroTrack India, a flight-tracking website focused on Indian airspace, currently a prototype on
simulated data. I'd like to understand commercial licensing for the Enterprise API before launch.

Use case: live positions for aircraft over India (about 6–37°N, 68–98°E), refreshed every 1–5 seconds,
displayed on our own public website with a free ad-supported tier and possibly a paid tier. No resale, no
public API and no redistribution of raw data. We may keep 7–30 days of sampled history for playback.

Could you share:
1. Whether a commercial licence for public display on an ad-supported site is available, and its terms.
2. Pricing for: A) up to 5,000 monthly users, B) up to 50,000, C) up to 250,000, or the pricing basis you
   use (for example per query, per region or flat).
3. Whether a regional (India-only) feed or query is possible, and the expected latency.
4. Attribution, caching and history-storage rules, and any guidance on military or sensitive aircraft for a
   public display in India.
5. Whether a demo key is available for evaluation.

Thank you,
[Your name]
[Project or company name, city, India]
[Email] · [Phone, optional]

---

## 4. adsb.lol (terms clarification)

**Subject:** Question about using the adsb.lol API for a public website

Hi,

Thanks for running adsb.lol. I'm building AeroTrack India, a flight-tracking website focused on India, and I
tested your API while comparing coverage. It covered Mumbai better than the other free sources I tried.

Before I go further, could you clarify:
1. May the live API data be shown on a public website? And on one with ads, or only a non-commercial one?
2. Is the live data under the ODbL like your historical archives, and what attribution do you want?
3. Is the 500 requests per day limit fixed, or is there a key or a higher limit (for example for feeders)? A
   live map would need a request every few seconds for one region.
4. Would feeding adsb.lol from a receiver in India change any of this? I'm checking the legal side of running
   one first.

Thanks,
[Your name] · [Email] · [GitHub, optional]

---

## 5. airplanes.live (non-commercial API access)

Their API returned: "Please contact us … Your email MUST include any links, a description of the project, and
any information you deem appropriate."

**Subject:** API access request: AeroTrack India (non-commercial prototype)

Hello,

I'd like to request API access for AeroTrack India, a personal, non-commercial flight-tracking prototype
focused on Indian airspace.

- **What it is:** a Java (Spring Boot) backend that polls one area, validates positions and streams them over
  WebSocket to a React and MapLibre map. It is private and not publicly hosted.
- **Planned use:** compare coverage over Indian cities (Mumbai, Delhi, Bengaluru, Chennai, Kolkata,
  Hyderabad) with other free sources, and show a live map for my own use.
- **Request rate:** one area query at a time, no more than one request every 5 seconds, using the
  `/v2/point/{lat}/{lon}/{radius}` endpoint with a radius of 100–250 nm.
- **Credit:** airplanes.live would be credited and linked on the map whenever its data is shown.
- **Links:** [GitHub repository or screenshot link]

If the project ever becomes commercial, I'll contact you about proper licensing first.

Thank you,
[Your name] · [Email]

---

## 6. Survey of India (permission to reproduce the boundary)

Needed before the public site shows India's boundary from SoI data (docs/map-boundaries.md). SoI's copyright policy
asks for written permission.

**Subject:** Request for permission: India's international boundary on a flight-tracking website

Dear Sir/Madam,

I am developing AeroTrack India, a website that shows aircraft positions on a map of India. To depict India's
boundary correctly, as the Guidelines for Geospatial Data (DST, 15 February 2021) require, I would like to use Survey
of India's "International Boundary Vector data (Outline of India)" (generalized at 1:16m), downloaded from the
Outline Maps of India page.

I request written permission to reproduce this boundary on the website, as follows:
1. The boundary is drawn as a line on an interactive web map. It is reprojected to WGS84 and simplified to about
   250 m for display, which is well within its 1:16m generalization; it is not otherwise altered.
2. It is shown at national and regional zoom levels only, and the map carries the credit
   "Source: Survey of India, Government of India".
3. The data file itself is not offered for download or redistribution.
4. The site is currently non-commercial and shows simulated aircraft. If it later becomes commercial, please let
   me know whether separate permission or a different product (for example larger-scale boundary data) is needed.

I would also be grateful for guidance on whether state and Union Territory boundaries should be shown as well,
and which Survey of India product is appropriate for that.

Thank you,
[Your name]
[City, India] · [Email] · [Phone]

---

## Comparing the replies

Put each answer in the tracker, then check:

- [ ] **Display rights in writing:** public website, with ads, and with a paid tier.
- [ ] **Price at each scenario (A, B, C)** in INR per month, including tax and currency conversion.
- [ ] **What the price is based on:** users, queries, messages, region or flat. Per-query pricing grows with
      traffic; flat pricing is easier to plan.
- [ ] **Coverage over India:** ask for a sample or trial and run `scripts/coverage-compare.mjs`-style checks
      against it, especially around Mumbai.
- [ ] **Latency** from aircraft to delivery.
- [ ] **History:** whether storage is allowed, and for how long.
- [ ] **Attribution** wording and placement.
- [ ] **Term and exit:** minimum commitment, notice period, what happens to stored data afterwards.
- [ ] **Sensitive aircraft:** whether the feed filters military or blocked aircraft.

Then compare against the revenue estimate: about ₹50–150 per 1,000 ad page views (rough, unverified). A quote
above about ₹20,000 per month at scenario A means ads alone will not pay, and a paid tier is needed.
