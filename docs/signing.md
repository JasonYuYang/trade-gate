# 固定金鑰簽章

只要做一次。做完後，每次合併進 main，CI 產出的 `trade-gate-apk` 都用同一把金鑰，新版可以直接蓋過舊版。

## 1. 產生金鑰

在自己的電腦上做，不要在 repo 資料夾裡做。需要 `keytool`，裝 JDK（例如 Temurin 21）就有。

```
keytool -genkeypair -keystore trade-gate.p12 -storetype PKCS12 -alias trade-gate -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=trade-gate"
```

它會要你設一個密碼（至少 6 個字，請用英文和數字）。別名一定要是 `trade-gate`。

## 2. 備份

把 `trade-gate.p12` 和密碼存到安全的地方，例如密碼管理器。
**GitHub Secrets 存進去就看不到了，不能當備份。** 弄丟的話，以後的新版就蓋不過舊版，要匯出帳本、移除、重裝。
拿到這個檔案和密碼的人，可以做出能蓋過你 App 的假版本，所以不要傳給別人，也不要貼進對話。

## 3. 轉成文字

Windows（PowerShell），結果會在剪貼簿：

```
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$PWD\trade-gate.p12")) | Set-Clipboard
```

Mac，結果會在剪貼簿：

```
base64 -i trade-gate.p12 | pbcopy
```

## 4. 放進 GitHub

不要放在一般的 Actions Secrets，那裡的金鑰連還沒審過的 PR 都讀得到。

1. repo 的 Settings → Environments → New environment，名稱填 `release`。
2. Deployment branches and tags 選 Selected branches and tags，只加 `main`。
3. 在 Environment secrets 新增兩個：

| Name | Secret |
| --- | --- |
| `SIGNING_KEYSTORE_BASE64` | 第 3 步剪貼簿裡的文字 |
| `SIGNING_PASSWORD` | 第 1 步設的密碼 |

## 5. 安裝

合併進 main 後，到 Actions 那次 `android` 的結果下載 `trade-gate-apk`。
手機上如果已經有 debug 版：先匯出 JSON、移除舊版、安裝新版、再匯入。之後就不用再移除。

執行結果的摘要會列出金鑰的 SHA-256 指紋，每次都應該一樣。
