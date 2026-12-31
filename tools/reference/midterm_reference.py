#!/usr/bin/env python3
"""中期規則的第二份計算，和 Java 的 MidTermReplay 分開寫，用來逐筆比對進出場。

故意用不同的寫法：這裡先把每天的均線與通道整欄算好，再用一個小狀態機走過去；
Java 那份是每天現算。兩份只共用規則文字，不共用程式。

  python3 tools/reference/midterm_reference.py            重寫 midterm-trades.csv
  python3 tools/reference/midterm_reference.py --check    重算並和已提交的檔比對，不同就失敗
"""
import csv, os, sys
from datetime import datetime, timezone

HERE = os.path.dirname(os.path.abspath(__file__))
FIX = os.path.join(HERE, "..", "..", "rules", "src", "test", "resources", "fixtures")
OUT = os.path.join(FIX, "midterm-trades.csv")
SMA_N, CH_N, MIN_D = 200, 20, 0.005
SYMBOLS = [c + "USDT" for c in "BTC ETH SOL BNB SUI XRP DOGE AVAX".split()]
CAN_SHORT = {"BTCUSDT", "ETHUSDT"}  # 山寨幣不做空


def load(symbol):
    with open(os.path.join(FIX, f"{symbol}-1d.csv")) as f:
        return [(int(r["open_time"]), float(r["open"]), float(r["high"]), float(r["low"]), float(r["close"]))
                for r in csv.DictReader(f)]


def day(ms):
    return datetime.fromtimestamp(ms / 1000, tz=timezone.utc).strftime("%Y-%m-%d")


def columns(rows):
    closes = [r[4] for r in rows]
    n = len(closes)
    sma = [None] * n
    running = 0.0
    for i, c in enumerate(closes):
        running += c
        if i >= SMA_N:
            running -= closes[i - SMA_N]
        if i >= SMA_N - 1:
            # 重新加總，避免累加誤差和 Java 那份差在最後幾位
            sma[i] = sum(closes[i - SMA_N + 1:i + 1]) / SMA_N
    hi = [max(closes[i - CH_N + 1:i + 1]) if i >= CH_N - 1 else None for i in range(n)]
    lo = [min(closes[i - CH_N + 1:i + 1]) if i >= CH_N - 1 else None for i in range(n)]
    return closes, sma, hi, lo


def signal(c, sma, hi, lo):
    if sma is None:
        return None
    if c > sma and c >= hi:
        return "LONG"
    if c < sma and c <= lo:
        return "SHORT"
    return None


def trades(symbol):
    rows = load(symbol)
    closes, sma, hi, lo = columns(rows)
    out, pos = [], None
    for i, (t, o, h, l, c) in enumerate(rows):
        sig = signal(c, sma[i], hi[i], lo[i])
        mid = None if hi[i] is None else (hi[i] + lo[i]) / 2
        if pos is None:
            if sig == "SHORT" and symbol not in CAN_SHORT:
                continue
            if sig and abs(c - mid) / c >= MIN_D:
                pos = {"dir": sig, "t": t, "px": c, "stop": mid}
            continue
        long = pos["dir"] == "LONG"
        stop = pos["stop"]
        touched = l <= stop if long else h >= stop
        if touched:
            px = min(o, stop) if long else max(o, stop)
            out.append((symbol, pos["dir"], day(pos["t"]), pos["px"], day(t), px, "STOP"))
            pos = None
        elif sig and sig != pos["dir"]:
            out.append((symbol, pos["dir"], day(pos["t"]), pos["px"], day(t), c, "REVERSE_SIGNAL"))
            pos = None
        else:
            pos["stop"] = max(stop, mid) if long else min(stop, mid)
    if pos:
        out.append((symbol, pos["dir"], day(pos["t"]), pos["px"], "", "", "OPEN"))
    return out


def render():
    lines = ["symbol,dir,entry_date,entry_price,exit_date,exit_price,exit"]
    for s in SYMBOLS:
        for tr in trades(s):
            lines.append(",".join(repr(x) if isinstance(x, float) else str(x) for x in tr))
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    text = render()
    if "--check" in sys.argv:
        if open(OUT).read() != text:
            sys.exit("midterm-trades.csv 和重算的結果不同")
        print("ok", text.count("\n") - 1, "trades")
    else:
        open(OUT, "w").write(text)
        print("wrote", text.count("\n") - 1, "trades")
