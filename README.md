# Fog Mode

Warns a rail passenger when their connection is at risk because the first train is late, and
suggests the next train they could take instead. Finland only, using live data from
[Fintraffic Digitraffic](https://www.digitraffic.fi/en/railway-traffic/) (free, no API key).

**Status:** Phase 1 (engine), Phase 2 (AWS backend) and Phase 3 (web page) are built and
tested locally. Nothing is deployed to AWS yet. Java 21, Maven, AWS SAM, plain HTML/JS.

## Try it in 1 minute (no AWS needed)

```bash
mvn clean install        # build + tests
./fog serve              # open http://localhost:8080
```

This runs the real app on your laptop with the demo replay: pick Kerava → Pasila → Leppävaara,
choose R 9671 and U 8573, enter any email, and click "Confirm (demo)". The clock then runs 20×
faster, and in about 2 minutes you see the page go On track → Tight → Hurry → Missed (only when
U 8573 actually leaves), with the three emails on the page. `./fog serve live` uses real trains.

## Run it

```bash
mvn clean install                                   # build + all tests
./fog live-eta PSL                                  # live: commuter trains arriving at Pasila
./fog live-eta PSL 8652                             # live: one train today
./fog journey live TKL 9130 PSL 8331 LPV            # live: one check of a real connection
./fog journey live TKL 9130 PSL 8331 LPV 2          # same, +2 min personal change time
./fog journey replay replays/delayed-pasila.json    # replay: a delayed journey, minute by minute
./fog record KE 9671 PSL 8573 LPV 40 replays/x.json # record a real trip for later replay
```

Station codes are Digitraffic short codes (HKI Helsinki, PSL Pasila, TKL Tikkurila,
LPV Leppävaara, KE Kerava…). Times are shown as `18:42 Helsinki / 22:12 IST`.

## Layout

```
engine/  pure Java, JDK only. The decision logic plus the TrainDataSource interface
data/    Digitraffic HTTP client + replay source (both implement TrainDataSource)
demo/    command-line entry points
backend/ AWS Lambda handlers (HTTP API + minute-by-minute check), DynamoDB/SNS/Scheduler adapters,
         and a local server (same code, in-memory store, emails shown on the page)
web/     the web page: plain HTML/CSS/JS, no build step (Amplify hosts it as static files)
replays/ recorded / scripted journeys (Digitraffic JSON, frame by frame)
template.yaml  the AWS SAM template (everything in AWS is defined here)
```

The engine depends on nothing. `data` depends on the engine; `demo` and `backend` on both.
Phase 2 added `backend` and did not change the engine's logic.

## The core rule

```
time_to_change = leg2_departure − leg1_ETA
slack          = time_to_change − planned_change_time − staleness_margin
```

| Piece | Rule (defaults in `policy/*`, easy to change) |
|---|---|
| minimum change time | station base: ~3 min (HKI 5, TPE 4), + the passenger's own extra time |
| planned change time | minimum + 2 min if platforms differ (or a measured time for that exact platform pair), + 4 min if a platform is unknown |
| staleness_margin | 0 while data ≤ 2 min old, then +1 min per started 2 min, capped at 5 min |
| no live estimate | fall back to the timetable, but add **at least 3 min**: never assume on time |
| leg 2 departure | actual if it has left; a *fresh* delay estimate if any; otherwise the timetable |
| state | MISSED only once leg 2 has **actually left** without him (or a cancellation) · VERY_TIGHT if time_to_change < **minimum** but leg 2 is still there · AT_RISK if slack < 3 · else SAFE |
| hysteresis | worse news applies at once; better news must hold 2 checks, and SAFE needs slack ≥ 5 |
| alert | only when the confirmed state changes (a first check that is SAFE stays quiet) |

### Key decisions (and why)

- **Don't panic the passenger.** Having less than the *planned* time (5 min at Pasila with a
  platform change) is AT_RISK; less than the *minimum* (~3 min) is VERY_TIGHT ("hurry: U 8573
  leaves in 10 min, you'll have about 2 min to reach track 3"). "Missed" is said only after the
  connecting train has actually left, and not even then if he arrived with enough time. Alerts
  explain the numbers: "We plan for 5 min here: about 3 min to change
  trains, plus 2 min to change platform (track 7 → 3). These times are approximate: they vary
  from person to person and station to station."

- **UTC `Instant` everywhere.** Time zones only appear in `TimeDisplay`, the single formatter.
  Midnight and DST bugs can't creep into the maths, and the zones are easy to change. In alerts, a
  time on another calendar day than the check gets `(+1d)`, per zone.
- **How old the data is: we measure it ourselves.** Digitraffic has no per-row "last updated"
  field. We take the worse of (a) how old our snapshot is (missed polls) and (b) the time since the
  train last reported a real position (`actualTime`). Trains report at every station, including
  ones they pass through, so a long silence means the forecast is getting old.
- **Old data alone can't produce MISSED.** Uncertainty makes us cautious (AT_RISK), but MISSED
  is a firm "take the next train" message, so the best estimate itself must say so.
- **We don't trust a stale "leg 2 is late" report.** A late train can make up time, but it never
  leaves early, so we assume the timetable.
- **Ports and adapters.** `TrainDataSource` is the only seam between the engine and data. Live
  and replay data are swapped by passing a different object (plus a `SettableClock` for replay).
- **Stateless monitor.** `JourneyMonitor.check(journey, previousState)` returns the new state.
  Storing that state is the caller's job (DynamoDB in Phase 2), so a Lambda can call it as is.
- **Ring lines and midnight are handled properly.** `TrainStatus.segment(from, to)` searches in
  running order, so P/I trains that call at Pasila twice get the right call. Each leg also has its
  own departure date, because Digitraffic files a train starting after midnight under the next day.

## The demo replay

`replays/delayed-pasila.json` is **synthetic** (generated by `make_delayed_pasila.py`, in
Digitraffic's own JSON format, with illustrative train numbers). R 9671 drifts from on time to
7 min late, the feed goes quiet for 4 minutes, and the forecast flickers once. The result is
exactly three alerts: AT_RISK at 18:15, VERY_TIGHT ("hurry") at 18:28 and MISSED at 18:38
Helsinki, the moment U 8573 actually leaves. Each one suggests E 8577.
`ReplayScenarioTest` makes sure this stays true. Use `./fog record` to capture a real delayed trip.

## Making change times more accurate (roadmap)

| Idea | Status |
|---|---|
| Official minimum connection times per station (VR / journey planners) | **To research.** The per-station table is ready (`TransferTimePolicy.defaults()`); current values are assumptions. |
| Measured times for exact platform pairs (e.g. Pasila 7 → 3) | **Supported** via `withMeasuredPair(...)`; no pairs measured yet, so none are set. |
| Passenger setting: "I walk slowly / have luggage" | **Supported** as `Journey.extraChangeTime` (raises minimum and plan). UI comes in Phase 3. |
| Learn from feedback ("did you make it?") to tune times | **Future idea.** |

## Phase 3: the web page (`web/`)

1. **Plan:** pick From / Change at / To (station search), then pick your first train from a list,
   then your connection. Each connection shows "N min to change". Add email and, optionally,
   extra change time ("luggage, walking slowly"). No train numbers to type.
2. **Watch:** a big coloured state (On track / Tight / Hurry / Missed) with a live countdown:
   "U 8573 leaves Pasila in 8:27". The arithmetic is spelled out
   ("18:38 − 18:35 = 3 min to change. We plan for 5: about 3 to change trains + 2 for the platform
   change"), along with the next train if you miss it. Until the email is confirmed, a banner says
   "check your inbox".

Design choices:
- **No framework, no build step.** Three static files, easy to host on Amplify and easy to read.
  Everything from the API goes in with `textContent`, never `innerHTML`, so no XSS.
- **The countdown uses the server's clock** (`now` in every response) plus the time since the
  response arrived, so a phone with a wrong clock still counts down correctly. `clockRate` lets
  the same code run the 20× replay demo.
- **Same backend code locally and in Lambda.** `LocalServer` wires the same `ApiRouter`,
  `JourneyService` and `CheckService` to an in-memory store, an outbox and a local scheduler.
- Trips you started are remembered in this browser (localStorage), so you can find them again.

To host it on Amplify later: put the `ApiUrl` from `sam deploy` in `web/config.js`, then deploy
the `web/` folder (Amplify → Host web app → Deploy without Git → upload the folder as a zip).

## Phase 2: the AWS backend

```
                         POST /journeys ─┐
 passenger / web page ── GET  /journeys/{id} ──► Lambda Function URL ─► ApiFunction ──┬─► DynamoDB  (Journeys table)
                         DELETE /journeys/{id} ┘                                     ├─► SNS subscribe (confirmation email)
                                                                                     └─► EventBridge Scheduler: create
                                                                                         "journey-<id>", rate(1 minute)
 EventBridge Scheduler ── every minute, {"journeyId"} ──► CheckFunction ──► Digitraffic ──► JourneyMonitor (engine)
                                                              │
                                                              ├─► DynamoDB: save TrackerState + last check
                                                              ├─► SNS publish (only when the state changes)
                                                              └─► delete its own schedule when the trip is over
```

### The API

```bash
curl "$URL/stations"                          # Finnish passenger stations, for the search box
curl "$URL/trains?from=KE&to=PSL"             # the next trains between two stations
curl "$URL/trains?from=PSL&to=LPV&after=2026-12-17T16:27:00Z"   # connections after you arrive
curl -X POST "$URL/journeys" -H 'content-type: application/json' -d '{
  "email": "you@example.com", "origin": "KE", "leg1Train": 9671, "transfer": "PSL",
  "leg2Train": 8573, "destination": "LPV", "date": "2026-12-17", "extraChangeMinutes": 0 }'
# → 201 {"id": "…", "status": "ACTIVE", "email": "yo***@example.com", "emailConfirmed": false,
#        "message": "Check your inbox (and spam folder)…", …}
curl "$URL/journeys/<id>"            # status, the last check ("AT_RISK, 7 min to change…"), next train
curl -X DELETE "$URL/journeys/<id>"  # stop watching
```

`date` and `extraChangeMinutes` are optional. Registration checks the trip against live data
first: both trains must exist, stop at the stations in that order, and connect (leg 2 leaves after
leg 1 arrives, within 3 hours). A trip across midnight finds leg 2 under the next day by itself.

### Design decisions (and why)

- **Same ports-and-adapters idea as Phase 1.** `backend/core` (`JourneyService`, `CheckService`)
  holds the logic and talks to three interfaces: `JourneyStore`, `Notifier`, `CheckScheduler`.
  `backend/aws` implements them with DynamoDB, SNS and EventBridge Scheduler; the tests use
  in-memory fakes and run the whole demo replay through the backend.
- **One schedule per journey,** not one global cron that scans the table. Nothing runs when nobody
  is travelling, each journey is checked independently, and the schedule cleans itself up
  (`ActionAfterCompletion: DELETE`). The check deletes it earlier once leg 2 has left.
- **One SNS topic, one subscription per email address, with a filter policy**
  `{"recipient": ["you@example.com"]}`. Every alert carries a `recipient` attribute, so SNS delivers
  it only to that person. A passenger confirms once, for all their trips.
- **SNS email confirmation is part of the design.**
  - We subscribe at registration, so the confirmation email arrives while the passenger is still
    on the page. The API answers "check your inbox (and spam folder)"; the link expires in 3 days.
  - Until the link is clicked, checks still run and the status endpoint shows the situation, but
    **the tracker is not advanced and nothing is sent**. So the first email after confirming
    describes the situation as it is then, not a "change" they never heard about.
  - Confirmation is read from SNS (`PendingConfirmation`), then cached in DynamoDB.
  - For the demo, use an inbox that is already confirmed.
- **Optimistic locking.** Each item has a `version`; a save only succeeds if nobody saved in
  between. That covers a check racing a "stop" request. The loser retries on the next tick.
- **Send, then save.** If the save fails after the email went out, the next tick may repeat it. A
  repeated "hurry" email is better than a lost one.
- **Digitraffic down: keep the previous state.** The check records "No fresh train data" and tries
  again next minute. The staleness margin then grows on its own, so we never guess.
- **Privacy.** The email address is used only to address alerts. It is never logged, and the API
  returns it masked (`yo***@example.com`). Journey ids are random UUIDs.

### Staying in the free tier

| Service | What we use | Always-free allowance |
|---|---|---|
| Lambda (arm64, 512 MB) | ~60–200 calls per trip | 1M requests + 400,000 GB-s / month |
| EventBridge Scheduler | 1 invocation per journey per minute | 14M invocations / month |
| DynamoDB | **provisioned** 5 RCU / 5 WCU, TTL clean-up | 25 RCU + 25 WCU + 25 GB |
| SNS email | a few emails per trip | 1,000 email deliveries / month |
| Lambda Function URL | instead of API Gateway (whose free tier lasts only 12 months) | no extra charge |
| CloudWatch Logs | 7-day retention | 5 GB / month |

DynamoDB is provisioned, not on-demand, because on-demand is billed per request. New AWS accounts
(since July 2025) get a credit-based free plan; these always-free allowances apply on top of it.
To be safe, set an AWS Budget alert at $1.

### Deploy (needs your AWS account)

```bash
brew install awscli aws-sam-cli        # once
aws configure                          # once: an IAM user's access key, region eu-north-1 (Stockholm)
mvn clean package                      # builds backend/target/fog-mode-backend.jar
sam deploy --guided                    # first time: stack name fog-mode, region eu-north-1
                                       # later: just `sam deploy`
```

`sam deploy` uploads the jar we already built, so no Docker and no `sam build` are needed. The API
URL is printed as the `ApiUrl` output. To remove everything: `sam delete`.

### Known limits (fine for a hackathon, listed honestly)

- The API is public (no login), so anyone could register any email. SNS only *asks* that address
  to confirm, and nothing is sent unless they do. Phase 3 can add Cognito or a CAPTCHA.
- Checks run once a minute (the scheduler's smallest rate), so a state change is noticed within
  about a minute.
- Not yet tested against a real AWS account: the AWS calls are tested with recorded fake clients
  and the template with `cfn-lint`.
