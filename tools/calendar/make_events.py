#!/usr/bin/env python3
"""產生 events.json。日期照官方公布的日程手動填，時間由美東時間換算成 UTC（含夏令時間）。

  python3 tools/calendar/make_events.py [--check]

來源（2026-12-30 查）：
  FOMC   https://www.federalreserve.gov/newsevents/pressreleases/monetary20261112a.htm （2026-11-12 改版日程）
  CPI    https://www.bls.gov/schedule/news_release/cpi.htm
  非農   https://www.bls.gov/schedule/news_release/empsit.htm 、https://www.bls.gov/schedule/2027/home.htm
"""
import json, os, sys
from datetime import datetime, timezone
from zoneinfo import ZoneInfo

OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "events.json")
ET = ZoneInfo("America/New_York")
# 公布決議的那天（會議第二天）。10/26-27 是策略會議，官方說不公布決議，所以不列。
FOMC = "01-27 03-17 04-28 06-09 07-28 09-15 11-17".split()
CPI = "01-13 02-11 03-10 04-13 05-12 06-10 07-14 08-11 09-14 10-14 11-10 12-10".split()
NFP = "01-08 02-05 03-05 04-02 05-07 06-04 07-02 08-06 09-03 10-08 11-05 12-03".split()


def utc(day, hour, minute):
    t = datetime.strptime(f"2027-{day}", "%Y-%m-%d").replace(hour=hour, minute=minute, tzinfo=ET)
    return t.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def build():
    ev = [{"type": "FOMC", "at": utc(d, 14, 0)} for d in FOMC]
    ev += [{"type": "CPI", "at": utc(d, 8, 30)} for d in CPI]
    ev += [{"type": "NFP", "at": utc(d, 8, 30)} for d in NFP]
    ev.sort(key=lambda e: e["at"])
    return json.dumps({"version": 1, "checkedAt": "2026-12-30", "coversFrom": "2026-12-30T00:00:00Z",
                       "coversUntil": "2028-01-01T00:00:00Z", "events": ev}, indent=1) + "\n"


if __name__ == "__main__":
    text = build()
    if "--check" in sys.argv:
        if open(OUT).read() != text:
            sys.exit("events.json 和腳本不同，請重新產生")
        print("ok", len(json.loads(text)["events"]))
    else:
        open(OUT, "w").write(text)
        print("wrote", len(json.loads(text)["events"]))
