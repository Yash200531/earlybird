# Public JSON API

EarlyBird exposes the same numbers and live job list as the website, as read-only JSON. CORS allows `GET` from any origin (`Access-Control-Allow-Origin: *`). Base URL on production:

`https://earlybirdjobs.netlify.app/api/public`

Netlify passes every request on to the app on Render, `https://earlybird-22ht.onrender.com/api/public`, which answers
the same. If you call the API often, use the Render address: through Netlify, the per-address limit below sees
Netlify's servers, so all Netlify visitors share it.

Both endpoints are served by the web role (`PublicApiController`) and share the 60-second cache used by the HTML pages (`PublicData.CACHE`).

## Rate limits

From `TrafficLimits` (issue #56):

| Limit | Behaviour |
|---|---|
| Per client address | Burst of **60** requests, then about **1 per second**. Over that: **429** with `Retry-After`. |
| Whole site (pages + API together) | Shared daily budget (about 20,000 page/API views a day, with a short burst capacity). Past it: **503**. |
| When the website DB slots are busy | Cache misses that cannot get a DB turn within 2 seconds also return **503** (`PublicData.SiteBusyException`). |
| Website traffic for the day | Once the website has sent **40 MB** in a UTC day (`OutboundBudget`, issue #143), pages and the API answer **503** until 00:00 UTC. This keeps the service within Render's 5 GB a month. |

The client address is `CF-Connecting-IP` when present, otherwise the first `X-Forwarded-For` hop.

## `GET /api/public/stats`

Snapshot used by `/` and `/stats`: board count, recent postings and alerts, delivery latency, relevance, charts and weekly tops.

### Response fields

| Field | Type | Meaning |
|---|---|---|
| `boardsChecked` | number | Enabled job boards currently being checked. |
| `postingsLast24h` | number | New postings first seen in the last 24 hours. |
| `alertsLast7d` | number | Alerts sent in the last 7 days. |
| `deliveryP50` | string | Median time from a job being first seen to its instant alert being sent, formatted for display (for example `"33 s"`). A dash when unknown. |
| `deliveryP95` | string | 95th-percentile of that same delivery lag (for example `"52 s"`). |
| `publishedToAlertP50` | string | Median time from the board's publish time to the alert, when the board provides one (Greenhouse, Ashby, …). Formatted like delivery. |
| `publishedToAlertP95` | string | 95th-percentile of published → alert. |
| `alertRelevance` | string | Share of rated alerts marked relevant in the last 30 days, as a percentage string (for example `"72%"`), or `"–"` when nobody has rated yet. |
| `postingsPerDay` | array | Last 14 India calendar days. Each item is `{ "day": "2 Dec", "count": 120 }`. |
| `alertsPerDay` | array | Same shape as `postingsPerDay`, for alerts sent. |
| `topCompaniesThisWeek` | array | Up to 10 `{ "name": "…", "count": N }` companies with the most new postings in the last 7 days. |
| `topFresherSkillsThisWeek` | array | Up to 10 `{ "name": "…", "count": N }` skills appearing in fresher-friendly jobs in the last 7 days. |

Latency fields only count instant alerts sent within an hour of the job being found, so “recent matches” for older jobs do not inflate the numbers.

### Example

```bash
curl -sS https://earlybirdjobs.netlify.app/api/public/stats
```

```json
{
  "boardsChecked": 1159,
  "postingsLast24h": 1457,
  "alertsLast7d": 13,
  "deliveryP50": "33 s",
  "deliveryP95": "52 s",
  "publishedToAlertP50": "2.0 min",
  "publishedToAlertP95": "21.7 min",
  "alertRelevance": "0%",
  "postingsPerDay": [
    { "day": "20 Nov", "count": 0 },
    { "day": "21 Nov", "count": 0 }
  ],
  "alertsPerDay": [
    { "day": "20 Nov", "count": 0 },
    { "day": "21 Nov", "count": 0 }
  ],
  "topCompaniesThisWeek": [
    { "name": "WPP Media", "count": 90 },
    { "name": "SpaceX", "count": 67 }
  ],
  "topFresherSkillsThisWeek": [
    { "name": "Python", "count": 25 },
    { "name": "SQL", "count": 23 }
  ]
}
```

(`postingsPerDay`, `alertsPerDay` and the top lists are longer in a live response; trimmed here.)

## `GET /api/public/postings`

Newest open postings, the same rows as `/live`, as JSON. At most **50** rows (`PublicData.LIVE_LIMIT`).

### Query parameters

| Parameter | Meaning |
|---|---|
| `role` | Optional. One of the lowercase `RoleCategory` names except `other`: `backend`, `frontend`, `fullstack`, `mobile`, `data_engineering`, `data_science_ml`, `devops_sre_cloud`, `qa_test`, `security`, `embedded`. Matching is case-insensitive. Any other value (including `other`) is ignored and **all roles** are returned. |

### Response fields (each array element)

| Field | Type | Meaning |
|---|---|---|
| `company` | string | Employer name. |
| `title` | string | Job title. |
| `location` | string | Place / work-mode text shown on `/live` (may be empty). |
| `role` | string or null | Database role category value, or null while still tagging. |
| `tags` | string | Seniority · work mode · experience, or `"tagging…"` before tags exist. |
| `firstSeenAt` | string (ISO-8601 instant) | When EarlyBird first saw the posting. |
| `url` | string | Apply / posting URL. |

### Example

```bash
curl -sS 'https://earlybirdjobs.netlify.app/api/public/postings?role=backend'
```

```json
[
  {
    "company": "Temporal",
    "title": "Staff Software Engineer, Benchmarking",
    "location": "San Francisco, California · Remote",
    "role": "backend",
    "tags": "Staff plus · Remote",
    "firstSeenAt": "2026-12-02T22:33:18.329768Z",
    "url": "https://jobs.ashbyhq.com/temporal/ccdfac80-07eb-4796-8442-dd9639e3d415"
  },
  {
    "company": "Rockwell Automation",
    "title": "Senior Software Engineer",
    "location": "Pune, India",
    "role": "backend",
    "tags": "Senior · Hybrid · 5+ yrs",
    "firstSeenAt": "2026-12-02T22:27:31.586948Z",
    "url": "https://rockwellautomation.wd1.myworkdayjobs.com/External_Rockwell_Automation/job/Pune-India/Senior-Software-Engineer_R26-8846"
  }
]
```

(Live responses have up to 50 entries; only two are shown here.)
