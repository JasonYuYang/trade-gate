# trade-gate（開單守門）

Android 主畫面小工具。每天台北 08:00 日線收盤後，顯示 BTC、ETH 今天「可開多、可開空、減半開、不開」以及原因。

它只檢查規則，不預測漲跌、不自動下單、不連交易所帳戶，也不要求 API key。不是投資建議。

開發中：各階段以 PR 進行，尚無可安裝的版本。

## 程式怎麼分

- `rules/`：規則引擎。純 Java 模組，沒有 Android、網路或時鐘；「現在幾點」和所有資料都由呼叫的人傳進來。
  規則數字全部在 `RuleConfig.java`，並標版本。
- `core/`：抓資料、觀察清單、帳本、練習的邏輯。純 Java，用假的網路、儲存和時鐘測。
- `app/`：Android App 與小工具（目前只有空殼，之後的階段再加）。
- `tools/reference/`：中期規則的第二份計算（Python，和 Java 分開寫），以及抓固定歷史資料的腳本。

## 編譯與測試

需要 JDK 21（App 的截圖測試在 17 上會失敗；程式本身仍編成 17）與 Android SDK（platform 35、build-tools 35.0.0）：

```
python3 tools/reference/midterm_reference.py --check
ANDROID_HOME=/path/to/sdk ./gradlew :rules:test :core:test assembleDebug lintDebug
```

測試不連網路，用 `rules/src/test/resources/fixtures/` 的固定資料（幣安現貨日線，2017-08-17 至 2026-12-28）。
