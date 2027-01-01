# trade-gate（開單守門）

Android 主畫面小工具。每天台北 08:00 日線收盤後，顯示觀察清單裡每個幣今天「可開多、可開空、減半開、不開」以及原因。

它只檢查規則，不預測漲跌、不自動下單、不連交易所帳戶，也不要求 API key。不是投資建議。

## 有什麼

- **小工具**：中尺寸（4×2）列最要緊的幾個，大尺寸（4×4）是可捲動的完整清單。有持倉時先顯示「今天把止損移到 X」。
- **判斷**：每一條理由和下單數字；只要填總資金、風險、盈虧比。
- **幣種**：新增、排序、刪除，最多 20 個。順序就是優先順序。
- **練習**：用真實歷史日線出題，隱藏幣種和日期。
- **帳本**：模擬單、避險空單（USDT 本位、幣本位）、勝率、回撤、連虧、停手線；可匯出 JSON、CSV。
- **說明**：測試數字、弱點和限制。

止損一定要自己掛在交易所。Android 不保證準時更新：省電模式會延後，背景受限制時只有按 ↻ 或打開 App 才會更新。

## 安裝

到 Actions 結果下載：

- `trade-gate-apk`：合併進 main 後才有。用固定金鑰簽的，新版可以直接蓋過舊版，帳本會留著。
- `trade-gate-debug-apk`：PR 和 main 都有，試畫面用。每次的金鑰不同，更新前可能要先移除舊版。

**移除 App 會清掉帳本，請先匯出 JSON。** 從 debug 版換到固定金鑰版也要移除一次。
固定金鑰的設定步驟在 `docs/signing.md`。

還沒驗證的事（多數要用真機）列在 [`docs/unverified.md`](docs/unverified.md)。

## 程式怎麼分

- `rules/`：規則引擎。純 Java 模組，沒有 Android、網路或時鐘；「現在幾點」和所有資料都由呼叫的人傳進來。
  規則數字全部在 `RuleConfig.java`，並標版本。
- `core/`：抓資料、觀察清單、帳本、練習的邏輯。純 Java，用假的網路、儲存和時鐘測。
- `app/`：Android App 與小工具。
- `tools/calendar/`：產生 `events.json`（FOMC、CPI、非農）。官方改日程時要改這裡再重跑。
- `tools/icons/`：產生幣種圖示（來源 cryptocurrency-icons，CC0）。
- `tools/device/`：開模擬器、把小工具放上去截圖。
- `tools/reference/`：中期規則的第二份計算（Python，和 Java 分開寫），以及抓固定歷史資料的腳本。

## 編譯與測試

需要 JDK 21（App 的截圖測試在 17 上會失敗；程式本身仍編成 17）與 Android SDK（platform 35、build-tools 35.0.0）：

```
python3 tools/reference/midterm_reference.py --check
ANDROID_HOME=/path/to/sdk ./gradlew :rules:test :core:test testDebugUnitTest assembleDebug lintDebug
```

測試不連網路，用 `rules/src/test/resources/fixtures/` 的固定資料（幣安現貨日線，2017-08-17 至 2026-12-28）。

`app` 的測試會用 Robolectric 畫出小工具和每一頁並檢查截字，圖在 `app/build/shots/`。
第一次要下載約 700 MB 的 Android 框架；下載不到時，在 `local.properties` 寫 `robolectric.enabledSdks=31` 只跑一版。
