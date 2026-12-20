#!/usr/bin/env python3
"""Generates delayed-pasila.json: a hand-built (synthetic) replay in Digitraffic's JSON format.

Scenario (times UTC; Helsinki = UTC+2, IST = UTC+5:30), 17 Dec 2026:
  Leg 1  R 9671  Kerava 16:10 -> Pasila 16:27 (track 7)
  Leg 2  U 8573  Pasila 16:38 (track 3) -> Leppavaara 16:46
  Change at PSL: minimum about 3 min; we plan for 5 min (+2 min for the platform change).

R 9671 loses time steadily and really reaches Pasila at 16:36 (+9). The forecast lags behind,
the feed goes quiet 16:16-16:19 (patchy updates). At 16:26 there are 4 min to change (tight, but
above the 3 min minimum: still AT_RISK). At 16:28 only 2 min are left (VERY_TIGHT: hurry), and at
16:29 the forecast briefly improves to 3 min (hysteresis must hold). U 8573 leaves on time at
16:38, and only then is the connection MISSED.
Expected alerts: AT_RISK at 16:15, VERY_TIGHT at 16:28, MISSED at 16:38.

Train numbers are illustrative. Record a real trip with `./railbridge record ...`.
"""
import json
from datetime import datetime, timedelta, timezone
from pathlib import Path

DAY = "2026-12-17"


def t(hhmm):
    return datetime.fromisoformat(f"{DAY}T{hhmm}:00+00:00")


def iso(dt):
    return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%S.000Z")


# (station, type, scheduled, stopping, track)
LEG1 = [("KE", "DEPARTURE", "16:10", True, "2"),
        ("KRS", "ARRIVAL", "16:14", False, ""), ("KRS", "DEPARTURE", "16:14", False, ""),
        ("TKL", "ARRIVAL", "16:18", True, "3"), ("TKL", "DEPARTURE", "16:19", True, "3"),
        ("ML", "ARRIVAL", "16:22", False, ""), ("ML", "DEPARTURE", "16:22", False, ""),
        ("OLK", "ARRIVAL", "16:24", False, ""), ("OLK", "DEPARTURE", "16:24", False, ""),
        ("PSL", "ARRIVAL", "16:27", True, "7"), ("PSL", "DEPARTURE", "16:28", True, "7"),
        ("HKI", "ARRIVAL", "16:32", True, "9")]
# What really happened to R 9671 (minutes late at each row).
LEG1_TRUE_DELAY = [2, 3, 3, 4, 5, 6, 6, 8, 8, 9, 9, 9]
# What the traffic system forecast for not-yet-passed rows, at each frame time.
# Missing minutes = no data (the feed went quiet).
LEG1_FORECAST = {"16:05": 0, "16:08": 0, "16:10": 2, "16:12": 2, "16:13": 3, "16:15": 4,
                 "16:20": 5, "16:21": 5, "16:23": 6, "16:26": 7, "16:28": 9, "16:29": 8,
                 "16:30": 9, "16:32": 9, "16:34": 9, "16:36": 9, "16:38": 9}


def u_train(number, line, hki_dep, psl_dep, lpv_arr):
    psl_arr = (t(psl_dep) - timedelta(minutes=1)).strftime("%H:%M")
    hpl = (t(psl_dep) + timedelta(minutes=3)).strftime("%H:%M")  # passes Huopalahti 3 min after Pasila
    return number, line, [("HKI", "DEPARTURE", hki_dep, True, "4"),
                          ("PSL", "ARRIVAL", psl_arr, True, "3"), ("PSL", "DEPARTURE", psl_dep, True, "3"),
                          ("HPL", "ARRIVAL", hpl, False, ""), ("HPL", "DEPARTURE", hpl, False, ""),
                          ("LPV", "ARRIVAL", lpv_arr, True, "2")]


ON_TIME = [u_train(8573, "U", "16:33", "16:38", "16:46"),
           u_train(8577, "E", "16:43", "16:48", "16:57"),
           u_train(8581, "U", "16:53", "16:58", "17:06")]


def row(station, typ, sched, stopping, track, now, delay_true, forecast):
    s = t(sched)
    actual = s + timedelta(minutes=delay_true)
    r = {"stationShortCode": station, "type": typ, "trainStopping": stopping,
         "commercialTrack": track, "cancelled": False, "scheduledTime": iso(s)}
    if stopping:
        r["commercialStop"] = True
    if actual <= now:
        r["actualTime"] = iso(actual)
        r["differenceInMinutes"] = delay_true
    else:
        r["liveEstimateTime"] = iso(s + timedelta(minutes=forecast))
        r["differenceInMinutes"] = forecast
    return r


def train(number, line, ttype, rows):
    return {"trainNumber": number, "departureDate": DAY, "trainType": ttype, "commuterLineID": line,
            "cancelled": False, "version": 1, "timeTableRows": rows}


def frame(hhmm, forecast):
    now = t(hhmm)
    leg1 = train(9671, "R", "HL", [row(*r, now, d, forecast) for r, d in zip(LEG1, LEG1_TRUE_DELAY)])
    others = [train(n, line, "HL", [row(*r, now, 0, 0) for r in rows]) for n, line, rows in ON_TIME]
    return {"capturedAt": iso(now), "trains": [leg1, *others]}


replay = {
    "description": "SYNTHETIC: R 9671 Kerava→Pasila runs late; connection to U 8573 at Pasila (PSL) is lost",
    "journey": {"id": "demo-delayed-pasila", "origin": "KE", "leg1Train": 9671, "leg1Date": DAY,
                "transfer": "PSL", "leg2Train": 8573, "leg2Date": DAY, "destination": "LPV"},
    "start": iso(t("16:05")),
    "end": iso(t("16:40")),
    "frames": [frame(hhmm, fc) for hhmm, fc in LEG1_FORECAST.items()],
}

out = Path(__file__).with_name("delayed-pasila.json")
out.write_text(json.dumps(replay, indent=1) + "\n")
print(f"wrote {out} ({len(replay['frames'])} frames)")
