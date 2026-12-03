# Readify（三平台原生版 · Windows PC、Android & iOS / iPadOS）

> **© 2026 N09527. All rights reserved.** 本專案原始碼公開僅供檢視，**並非開源軟體**；未經書面同意不得複製、修改、散布或商業使用。詳見 [LICENSE](LICENSE) 與 [第三方元件授權聲明](THIRD_PARTY_NOTICES.md)。

全格式正體中文直橫排電子書與漫畫閱讀器，單一儲存庫同時內建 **Windows PC 桌面版**、**Android 原生版** 與 **iOS / iPadOS 通用原生版**：
- **`desktop/`（Windows 10 / 11 x64）**：Kotlin + Compose Multiplatform Desktop + Skia + 內嵌擴充執行主機（打包為免額外環境的 `.exe` 安裝程式）。
- **`app/`（Android 13～16，API 33–36）**：Kotlin + Jetpack Compose + 自訂 Canvas。
- **`ios/`（iPhone & iPad，iOS / iPadOS 16.0+）**：Swift + SwiftUI + CoreGraphics + PDFKit + 內嵌 OpenJ9 擴充執行主機（詳見 [ios/README.md](ios/README.md)）。

## 功能總覽
- **全格式閱讀支援**：
  - **文字書**：TXT（自動辨識 UTF-8 / UTF-16 / Big5 / GB18030 與分章）、EPUB、Kindle MOBI / AZW3（無 DRM，含複合 KF8、PalmDOC LZ77、HUFF/CDIC、EXTH 201/202 與 CRES 封面自動擷取）。
  - **漫畫與線上擴充來源**：相容 Tachiyomi / Mihon 擴充套件儲存庫與 `.apk` 套件，支援線上漫畫與本地漫畫（CBZ / ZIP / CBR RAR4&RAR5 / PDF）共用同一套雙頁、仿真翻頁、書脊陰影、`3->3&4` / `6->6&7` 精準跨頁對齊與 `±1` 頁跨頁微調引擎。
  - **PDF**：原版面高解析繪製、自動裁切白邊、夜間反白，以及一鍵切換文字重排模式。
- **正體中文直橫排與雙頁引擎**：
  - 直排／橫排一鍵切換，橫直書皆支援「自動雙頁／強制單頁／強制左右雙頁」＋中間仿真書脊陰影。
  - 支援自訂字型（`.ttf` / `.otf` / `.ttc`）與系統字型掃描、OpenCC 台灣繁簡轉換、目錄、書籤與全書搜尋。
  - 主題支援：**跟隨系統**、**淺色主題**、**深色主題**、**護眼米黃** 與 **電子紙（E-Ink）高對比無動畫模式**。
- **書架與多層資料夾管理**：
  - 支援無限層級子資料夾、麵包屑導覽、資料夾匯入保留子目錄結構（PC 版另支援檔案總管直接拖放匯入）、多標籤 `#Tag` 篩選與批次操作。
- **三平台互通雲端雙向同步與完整備份**：
  - 支援 **WebDAV**、**Google Drive**、**Microsoft OneDrive** 雙向同步，以及 **本機完整備份匯出／還原 (`.zip`)**（完整包含書架、資料夾、閱讀進度、書籤、閱讀設定、擴充儲存庫、擴充套件 `.apk`、釘選來源與來源偏好設定）。

---

## 發佈三平台版本（GitHub Releases 自動產出 `.exe` ＋ `.apk` ＋ `.ipa`）

本專案已設定 [`.github/workflows/release.yml`](.github/workflows/release.yml)，推送 `v*` 標籤或手動執行 `workflow_dispatch` 即可自動建置並掛載三平台安裝檔至 GitHub Releases。

---

## 授權與版權

Copyright © 2026 N09527. All rights reserved.

本專案原始碼公開於 GitHub 僅供檢視與參考，並非開放原始碼軟體。官方 Releases 安裝檔僅授權個人非商業使用；其餘權利均予保留，詳見 [LICENSE](LICENSE)。

第三方元件依其各自授權條款使用，清單見 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)；依 MPL-2.0 / GPL-2.0 / EPL-2.0 / LGPL-2.1 所需提供之原始碼隨各版本 Releases 一併提供。
