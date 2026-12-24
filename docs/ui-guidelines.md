# Readify UI 體感與設計規範（UI Guidelines）

建立日期：2026-12-24  
依據：最適化方案 §5、紅隊審查裁示（`gemini-01`，使用者 2026-12-24 全數採納）、使用者追加裁示（雙頁翻頁書脊軸心）

## 1. 產品約束與設計哲學

- **松墨青黛 · 典藏宣紙**：維持四套完整 ColorScheme（Day／Night／Sepia／E-Ink），靜態排版與低刺激閱讀優先。
- **E-Ink 零動畫**：開啟 E-Ink 模式或系統 Reduced Motion 時，動效層必須走「**直接跳切**」分支——**不掛動畫修飾符**，而不是僅將時長設為 `0`。
- **零新依賴、非常駐渲染**：僅使用 Compose／SwiftUI 內建 API，禁止為了視覺裝飾引入外部動畫函式庫或常駐 WebGL／Shader 繪製。

## 2. 明文禁用清單（10 項，禁止出現在新增程式碼）

1. 動態／粒子／Aurora 背景
2. 液態金屬與果凍形變
3. 邊框光束循環
4. 游標特效
5. Glitch／Decrypt 文字
6. 無限跑馬燈
7. 正文區任何裝飾動畫
8. shimmer 掃光骨架
9. 即時背景模糊／毛玻璃（Backdrop Blur／Acrylic）——一律改用純色底（`scheme.surface`／`cs.surface`／`Color.White`）
10. Overscroll 回彈／拉伸變形（Android 以 `LocalOverscrollFactory provides null` 全域關閉；Desktop JVM／Compose Multiplatform 1.7.3 無此拉伸特效亦無 `LocalOverscrollConfiguration` API，升級 CMP 1.8+ 後再複核）

## 3. 已刪除提案（不實作、若有類似效果應移除）

1. **書封 shared-element 轉場**（`SharedTransitionLayout`／`sharedElement`／`matchedGeometryEffect`）：開書首幀搶占主執行緒，在三平台與低規 E-Ink 上屬體感負資產。
2. **進度滾動數字**（`AnimatedContent`／rolling ticker）：翻頁或拖曳時持續重繪，造成正文視線餘光干擾與 E-Ink 進度列殘影。進度數字一律採靜態等寬數字（`fontFeatureSettings = "tnum"`）。

## 4. Motion Token 與全域動效閘門

正本檔案：
- Android：`app/src/main/java/com/inkflow/reader/ui/theme/ReadifyMotion.kt`
- Desktop：`desktop/src/main/kotlin/com/inkflow/reader/desktop/ui/ReadifyMotion.kt`

| Token | 數值 | 用途 |
|---|---|---|
| `ScreenCrossfadeMs` | Android `180` / Desktop `150` | 頂層頁面切換（閘門關閉時直切，不掛 `Crossfade`） |
| `FilterPillSlideMs` | `160` | 書架篩選滑動底襯 |
| `ListItemMoveMs` | `180` | 書架小幅變動限定 `animateItem` 位移 |
| `PanelToggleMs` | `160` | Desktop 頂緣懸浮提示列淡入淡出 |
| `ScrollbarHoverMs` | `180` | Desktop 捲軸 hover 轉場 |
| `PageTurnDesktopMs` | `270` | Desktop 翻頁轉場 |
| `PageTurnSlideTapMs` / `VisualPageTurnSlideTapMs` | `460L` / `440L` | Android 點擊滑動翻頁 |
| `PageTurnCurlTapMs` / `VisualPageTurnCurlTapMs` | `540L` / `520L` | Android 點擊仿真翻頁 |
| `PageTurnSlideDragMaxMs` / `MinMs` | `420L` / `200L` | Android 拖曳滑動收尾 |
| `PageTurnCurlCommitMaxMs` / `MinMs` / `CancelMs` | `480L` / `260L` / `280L` | Android 拖曳仿真收尾／取消 |
| `SkeletonDelayMs` | `200L` | Calm Skeleton 延遲顯示門檻 |

閘門規則：
- Android：`isMotionAllowed(eInkMode, Settings.Global.ANIMATOR_DURATION_SCALE == 0f)`
- Desktop：`isMotionAllowed(eInkMode, System.getProperty("readify.reducedMotion") == "true")`
- 禁止於 UI 元件內硬寫 `durationMillis`／`hoverDurationMillis` 數字；關閉時必須走無動畫修飾符分支。

## 5. 書架微互動包

- **滑動底襯（`ReadifySlidingFilterBar`）**：閱讀狀態篩選列使用純色底襯滑動；E-Ink 或 Reduced Motion 下走 `StaticPillBacking`，不建立 `animateDpAsState`。
- **小幅變動限定 `animateItem`**：透過 `ReadifyMotionTokens.isSmallListDelta(prevKeys, nextKeys)` 判斷：
  - 僅在新增／移除合計 `<= 2` 筆、保留項目相對順序不變（`inversions == 0`）且位移格數 `<= 2` 時啟用 `Modifier.animateItem(fadeInSpec = null, placementSpec = tween(ListItemMoveMs), fadeOutSpec = null)`。
  - 切換篩選條件、變更排序、或大量異動時不掛 `animateItem`，直接跳切。
- 驗收指標應量測「篩選操作後到列表穩定可點」耗時，不以平均 FPS 取代。

## 6. 統一 Calm Skeleton

正本檔案：
- Android：`app/src/main/java/com/inkflow/reader/ui/theme/ReadifySkeleton.kt`
- Desktop：`desktop/src/main/kotlin/com/inkflow/reader/desktop/ui/ReadifySkeleton.kt`

- 僅允許靜態純色塊占位（`CalmSkeletonBox`／`CalmBrowseSkeletonGrid`），禁用 shimmer。
- 所有骨架與載入覆層必須經過 `rememberDelayedLoading(isLoading, 200L)`：**載入未逾 200ms 不渲染骨架或轉圈**，避免快速載入閃動與 E-Ink 多餘刷新。
- 骨架網格上方不得並置旋轉 spinner（移除競爭動態元素）。

## 7. 閱讀中原地展開面板契約

- 字體、主題、排版與亮度／調光等快捷設定原地展開，不跳轉離開閱讀器。
- **純色底**：所有 HUD 工具列、浮動進度列與設定面板底色一律使用純色（`scheme.surface`／`cs.surface`／`Color.White`），禁用毛玻璃與半透明 `surface.copy(alpha = ...)`。
- **焦點與關閉契約**：開啟面板時將焦點移入面板容器（`panelFocusRequester`）；按 `Esc`、系統返回鍵（`BackHandler`）、關閉按鈕或點外區域立即收合面板並將焦點還原至閱讀區（`rootFocusRequester`）。
- **會話亮度／調光**：
  - Android：非 E-Ink 模式下提供「會話亮度（離開還原）」，調整 `Window.attributes.screenBrightness` 並於 `DisposableEffect` 離開時還原。
  - Desktop：非 E-Ink 模式下提供「閱讀調光（離開還原）」，採無互動純黑覆層，離開閱讀器自動解除，無模糊運算。
- **靜態進度數字**：進度百分比與頁碼使用 `fontFeatureSettings = "tnum"` 靜態顯示，不做滾動數字。

## 8. 雙頁翻頁動畫的書脊軸心規則

正本檔案：`SpineFlipGeometry.kt`（Android `app/src/main/java/com/inkflow/reader/engine/`、Desktop `desktop/src/main/kotlin/com/inkflow/reader/engine/`）

- 雙頁模式且帶書脊陰影（`isDualPage && settings.effectiveSpineShadow`）時，`SIMULATION` 翻頁**必須以書脊軸心 `spineX` 為中心旋轉翻動**（`spineX = (leftRect.right + rightRect.left) / 2f`）。
- 前半程（`p < 0.5`）翻起當前頁半頁、內緣鎖死於 `spineX`；後半程（`p >= 0.5`）自 `spineX` 展開目標頁對應半頁。
- 投射陰影寬度、透明度與折線對比度僅由 `sin(π·p)` 與 `max(leafSpan, landingSpan)` 決定，保證在 `p = 0.5` 處連續不跳變。
- 單頁模式（`!isDualPage`）或未開書脊陰影時**不適用**書脊軸心（維持原單頁外角貝茲捲曲）。
- E-Ink 或 Reduced Motion 下照全域閘門直接跳切，不受本項影響。
- **Desktop 限制註記**：Desktop Compose `1.7.3` 的單棵視圖樹 `InteractivePageTurnBox` 未保留前一跨頁雙離屏 Bitmap，因此 `DualPageSpineFlipOverlay` 採鎖定於 `spineX` 的鉸鏈紙背葉片與連續陰影；升級至 Compose Multiplatform `1.8+` 後可評估 `rememberGraphicsLayer()` 補齊實像素前後頁。

## 9. iOS（SwiftUI）對應差異盤點（唯讀，待後續獨立件處理）

| 面向 | iOS 現況（只讀掃描） | 建議動作 |
|---|---|---|
| 動效 Token 與 Reduced Motion | `BookshelfScreen.swift:1346,1359`、`ReaderScreen.swift:135`、`VisualReaderScreen.swift:72`、`SourceBrowseScreen.swift:177,190`、`OnlineWorkScreen.swift:364,737,846,877` 散落 `.spring`／`.easeOut`／`.easeInOut`，未讀取 `@Environment(\.accessibilityReduceMotion)` | 建立 `ReadifyMotionTokens` 並讀取 `accessibilityReduceMotion` 改走無動畫直切 |
| Calm Skeleton 200ms 門檻 | `ExtensionUiComponents.swift:7` 已有靜態骨架概念（無 shimmer），缺 `200ms` 延遲門檻 | 補 `.task` 延遲 200ms 狀態閘門 |
| 面板契約與 Overscroll | 無毛玻璃、進度為靜態文字 | 評估補會話級 `UIScreen.main.brightness` 離開還原、iPad `.onKeyPress(.escape)`、`@AccessibilityFocusState` 與 `.scrollBounceBehavior(.basedOnSize)` |
| 雙頁書脊軸心 | `SpreadRenderer.swift:130,342` 與 `VisualPageCanvasView.swift:438` 雙頁繪有書脊陰影，但 `PageCurlRenderer.swift:91` 仍對整份跨頁做外角貝茲捲曲 | 移植 `SpineFlipGeometry` 至 Swift，雙頁帶書脊陰影時改繞 `spineX` 翻動 |

## 10. PR 自檢清單

- [ ] 新增程式碼無硬寫 `durationMillis`／`hoverDurationMillis`
- [ ] E-Ink 與 Reduced Motion 走無動畫修飾符的直切分支
- [ ] 無 `shimmer`、毛玻璃、即時模糊、`surface.copy(alpha = ...)`、Overscroll 拉伸、shared-element、滾動數字
- [ ] `animateItem` 僅於 `isSmallListDelta` 條件下掛載
- [ ] 骨架／載入覆層皆受 `200ms` 延遲門檻保護且無競爭 spinner
- [ ] 雙頁帶書脊陰影之 `SIMULATION` 翻頁繞 `spineX` 旋轉且陰影連續
- [ ] 零新依賴、無刪檔、未回退資料安全修正
- [ ] Android 與 Desktop 單元測試及 CI 建置全綠
