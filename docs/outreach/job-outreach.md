# Job outreach: showing AeroTrack India to flight-tracking companies

Goal: get a conversation (an interview or a referral) at companies in the flight-tracking field by showing
a real project, not by sending a CV alone. This is separate from [provider-emails.md](provider-emails.md),
which is about data licences.

## Rules before you send anything

1. **Do not send the live-data site.** The adsb.fi, adsb.lol and OpenSky data are for personal, non-commercial
   use, and the Render service runs in private live mode with a password. Send these instead:
   - the GitHub repo (`Kartikmaurya18/airtrackor`), with the README pinned;
   - a 60 to 90 second screen recording of the live map (you may record it yourself; do not publish a link
     that lets others see the live feed);
   - optionally a synthetic-data demo link (the data is simulated and labelled).
2. **Say what is true.** Built alone, on free data, as a prototype, no users yet. Companies check, and an
   honest "I built this to learn how your product works" lands better than a claim of scale.
3. **Write to a person, not a generic inbox.** Find an engineering manager, a tech lead or a recruiter for the
   team on LinkedIn or the careers page. A named, short email is answered far more often than a bulk one.
   Send each company its own version (change the one line marked `[company-specific]`).
4. **Apply through the official careers page too**, and mention the project in the application. An email does
   not replace it.
5. **Fill in every `[bracket]`.** Never send a draft with a placeholder in it.

## What to link

| Item | Why |
| --- | --- |
| GitHub repo | They can read the code, tests and docs. |
| Screen recording | Shows it working in 60 seconds without them running anything. |
| `docs/performance.md` | Measured numbers (aircraft per second, latency), not claims. |
| `docs/decision-log.md` | Shows how you make and record engineering decisions. |

## The pitch, in one paragraph (reuse in every email)

I built AeroTrack India, a live flight tracker for Indian airspace. A Java 21 / Spring Boot backend merges
three public ADS-B sources (adsb.fi, adsb.lol, OpenSky) with a primary and gap-fill rule, validates positions,
keeps the latest state in memory and streams changes to a React + MapLibre map over WebSocket. It also has
stored history and playback, airports, search and filters, alerts and a watchlist, analytics, a monitoring
panel and a dark mode. About 200 backend tests pass, and the performance numbers are measured and written up.

Only claim things you can show in the repo. If a feature is unfinished, leave it out or say so.

## Email 1: engineering team (Flightradar24, FlightAware, RadarBox/AirNav, Plane Finder, ADS-B Exchange)

**Subject:** Flight tracker I built on ADS-B data, and a question about [role / team]

Hello [Name],

I'm [your name], a [your degree / current role] from [city], India. Flight tracking has interested me since
I was a child, and this year I built a working tracker for Indian airspace to learn how products like
[company] work under the hood.

[paste the one-paragraph pitch, shortened to 3 sentences]

The code, tests and design notes are here: [GitHub link]. A 90-second recording of it running: [video link].

[company-specific: one sentence on something real about them, for example a recent product change, a blog
post by their engineers, or the coverage problem in a region they publish about.]

I'm looking for [a junior / graduate / internship] role in [backend / full-stack / data] and would be glad to
talk to anyone on your team, or to be pointed to the right opening. I applied on your careers page for
[role title / reference] on [date].

Thank you for your time.
[Name] · [phone] · [LinkedIn] · [GitHub profile]

## Email 2: short LinkedIn message (300 characters is the usual limit)

Hi [Name], I built a live flight tracker for Indian airspace (Java, React, three ADS-B sources, tested and
documented): [GitHub link]. I'm applying for [role] at [company]. Could I ask you for 10 minutes, or who is
the right person to talk to?

## Email 3: Indian companies and agencies (airlines' tech teams, airport operators, aviation-data startups)

**Subject:** Indian-airspace flight tracker (open code) from a developer looking for [role]

Hello [Name],

I'm [your name] from [city]. I built AeroTrack India, a flight tracker covering Indian airspace, including the
metro approaches around Delhi, Mumbai, Bengaluru, Chennai and Kolkata. It shows live traffic, airports, history
playback and alerts, and I measured how it behaves under load. Code and a short video: [GitHub link],
[video link].

I'm interested in aviation software and would like to apply [role / team]. I'd value any advice on where my
skills fit best at [company].

Thank you,
[Name] · [phone] · [LinkedIn]

## Email 4: a follow-up after 7 to 10 days (once only)

**Subject:** Re: [original subject]

Hello [Name], I'm following up in case my note got buried. In short: a tested live flight tracker for Indian
airspace ([GitHub link]), and I'm applying for [role]. If another person is the right contact, I'd be grateful
for a pointer. Thank you.

## Tracker

| Company | Contact (name, role) | Where found | Application done | Email sent | Follow-up sent | Reply |
| --- | --- | --- | --- | --- | --- | --- |
| Flightradar24 | | careers page, LinkedIn | | | | |
| FlightAware | | | | | | |
| ADS-B Exchange | | | | | | |
| RadarBox / AirNav | | | | | | |
| Plane Finder | | | | | | |
| OpenSky Network (research team) | | | | | | |
| [Indian aviation company] | | | | | | |

## Before you send: checklist

- [ ] The repo README opens with what it is, a screenshot and how to run it, and has no secrets in history
      (rotate the OpenSky secret and the Neon password you pasted earlier).
- [ ] The README's data rules are visible, so nobody thinks you are redistributing live data.
- [ ] The video shows the map, a click on an aircraft, playback and dark mode, and does not show passwords.
- [ ] Your CV is one page, lists this project first, and links the same repo.
- [ ] Each email names the person and the company, and has no leftover `[bracket]`.
- [ ] You send no more than 3 to 5 a day, so you can tailor each one.
