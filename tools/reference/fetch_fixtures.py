#!/usr/bin/env python3
"""抓固定的歷史日線（幣安現貨，已收盤），存成測試用的 CSV。

只在要更新固定資料時手動跑；測試與 CI 不連網路。
用法：python3 tools/reference/fetch_fixtures.py 2026-12-28
（參數是最後一根日線的 UTC 開盤日，含當日。）
"""
import csv, json, sys, datetime as dt, urllib.request, os

BASE = "https://data-api.binance.vision/api/v3/klines"
DAY = 86_400_000
OUT = os.path.join(os.path.dirname(__file__), "..", "..", "rules", "src", "test", "resources", "fixtures")


def fetch(symbol, last_open_ms):
    rows, start = [], 0
    while True:
        url = f"{BASE}?symbol={symbol}&interval=1d&limit=1000&startTime={start}&endTime={last_open_ms}"
        with urllib.request.urlopen(url, timeout=30) as r:
            page = json.load(r)
        if not page:
            break
        rows += page
        start = page[-1][0] + DAY
        if len(page) < 1000 or start > last_open_ms:
            break
    return rows


def main():
    last = dt.datetime.strptime(sys.argv[1], "%Y-%m-%d").replace(tzinfo=dt.timezone.utc)
    last_ms = int(last.timestamp() * 1000)
    for symbol in ("BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "SUIUSDT", "XRPUSDT", "DOGEUSDT", "AVAXUSDT"):
        rows = fetch(symbol, last_ms)
        path = os.path.join(OUT, f"{symbol}-1d.csv")
        with open(path, "w", newline="") as f:
            w = csv.writer(f, lineterminator="\n")
            w.writerow(["open_time", "open", "high", "low", "close", "close_time"])
            for k in rows:
                w.writerow([k[0], k[1], k[2], k[3], k[4], k[6]])
        print(symbol, len(rows), rows[0][0], rows[-1][0])


if __name__ == "__main__":
    main()
