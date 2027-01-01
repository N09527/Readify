import Foundation
import SwiftUI
import UIKit

enum BookFormat: String, Codable, CaseIterable {
    case TXT
    case EPUB
    case PDF
    case CBZ
    case CBR
    case ZIP
    case MOBI
    case AZW3
    case ONLINE

    var label: String {
        switch self {
        case .ONLINE: return "線上"
        default: return rawValue
        }
    }
}

enum BookContentType: String, Codable, CaseIterable {
    case TEXT
    case COMIC
    case PDF

    var label: String {
        switch self {
        case .TEXT: return "文字"
        case .COMIC: return "漫畫"
        case .PDF: return "PDF"
        }
    }
}

enum ReadStatusFilter: String, CaseIterable, Identifiable {
    case ALL
    case UNREAD
    case READING
    case FINISHED

    var id: String { rawValue }

    var label: String {
        switch self {
        case .ALL: return "全部"
        case .UNREAD: return "未讀"
        case .READING: return "閱讀中"
        case .FINISHED: return "已讀"
        }
    }
}

enum ShelfSortField: String, Codable, CaseIterable, Identifiable {
    case ADDED_TIME
    case TITLE
    case AUTHOR

    var id: String { rawValue }

    var label: String {
        switch self {
        case .ADDED_TIME: return "加入時間"
        case .TITLE: return "書名"
        case .AUTHOR: return "作者"
        }
    }
}

enum ShelfCoverSize: String, Codable, CaseIterable, Identifiable {
    case COMPACT
    case STANDARD
    case MEDIUM
    case LARGE
    case EXTRA_LARGE

    var id: String { rawValue }

    var label: String {
        switch self {
        case .COMPACT: return "緊湊"
        case .STANDARD: return "標準"
        case .MEDIUM: return "中"
        case .LARGE: return "大"
        case .EXTRA_LARGE: return "特大"
        }
    }

    var minWidth: CGFloat {
        switch self {
        case .COMPACT: return 95
        case .STANDARD: return 115
        case .MEDIUM: return 150
        case .LARGE: return 200
        case .EXTRA_LARGE: return 265
        }
    }

    var gridSpacing: CGFloat {
        switch self {
        case .COMPACT: return 10
        case .STANDARD: return 14
        case .MEDIUM: return 16
        case .LARGE: return 20
        case .EXTRA_LARGE: return 24
        }
    }

    var cornerRadius: CGFloat {
        switch self {
        case .COMPACT, .STANDARD: return 7
        case .MEDIUM: return 9
        case .LARGE: return 11
        case .EXTRA_LARGE: return 13
        }
    }

    func stepLarger() -> ShelfCoverSize {
        let all = Self.allCases
        guard let idx = all.firstIndex(of: self), idx + 1 < all.count else { return self }
        return all[idx + 1]
    }

    func stepSmaller() -> ShelfCoverSize {
        let all = Self.allCases
        guard let idx = all.firstIndex(of: self), idx > 0 else { return self }
        return all[idx - 1]
    }
}

enum FolderPaths {
    static let root = ""
    static let rootLabel = "書架根目錄"

    static func sanitizeSegmentName(_ raw: String) -> String {
        let cleaned = raw
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "/", with: "／")
            .replacingOccurrences(of: "\\", with: "＼")
        return (cleaned == "." || cleaned == "..") ? "" : cleaned
    }

    static func normalize(_ rawPath: String) -> String {
        let trimmed = rawPath.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return root }
        return trimmed
            .replacingOccurrences(of: "\\", with: "/")
            .split(separator: "/", omittingEmptySubsequences: true)
            .map { sanitizeSegmentName(String($0)) }
            .filter { !$0.isEmpty }
            .joined(separator: "/")
    }

    static func join(_ parentPath: String, _ childRelativePath: String) -> String {
        let parent = normalize(parentPath)
        let child = normalize(childRelativePath)
        if parent.isEmpty { return child }
        if child.isEmpty { return parent }
        return "\(parent)/\(child)"
    }

    static func joinSegment(_ parentPath: String, _ rawSegmentName: String) -> String {
        let seg = sanitizeSegmentName(rawSegmentName)
        let parent = normalize(parentPath)
        if seg.isEmpty { return parent }
        return parent.isEmpty ? seg : "\(parent)/\(seg)"
    }

    static func parentOf(_ path: String) -> String {
        let norm = normalize(path)
        guard let slash = norm.lastIndex(of: "/") else { return root }
        return String(norm[..<slash])
    }

    static func nameOf(_ path: String) -> String {
        let norm = normalize(path)
        if norm.isEmpty { return rootLabel }
        guard let slash = norm.lastIndex(of: "/") else { return norm }
        return String(norm[norm.index(after: slash)...])
    }

    static func depthOf(_ path: String) -> Int {
        let norm = normalize(path)
        if norm.isEmpty { return 0 }
        return norm.filter { $0 == "/" }.count + 1
    }

    static func ancestorsAndSelf(_ path: String) -> [String] {
        let norm = normalize(path)
        if norm.isEmpty { return [] }
        let parts = norm.split(separator: "/").map(String.init)
        return (0..<parts.count).map { idx in
            parts[0...idx].joined(separator: "/")
        }
    }

    static func isInsideOrEqual(_ candidatePath: String, _ folderPath: String) -> Bool {
        let candidate = normalize(candidatePath)
        let folder = normalize(folderPath)
        if folder.isEmpty { return true }
        return candidate == folder || candidate.hasPrefix("\(folder)/")
    }

    static func isStrictDescendant(_ candidatePath: String, _ folderPath: String) -> Bool {
        let candidate = normalize(candidatePath)
        let folder = normalize(folderPath)
        if folder.isEmpty { return !candidate.isEmpty }
        return candidate.hasPrefix("\(folder)/")
    }

    static func rewritePrefix(_ path: String, oldPrefix: String, newPrefix: String) -> String {
        let norm = normalize(path)
        let oldNorm = normalize(oldPrefix)
        let newNorm = normalize(newPrefix)
        if oldNorm.isEmpty { return norm }
        if norm == oldNorm { return newNorm }
        let prefixWithSlash = "\(oldNorm)/"
        if norm.hasPrefix(prefixWithSlash) {
            let remainder = String(norm.dropFirst(prefixWithSlash.count))
            return newNorm.isEmpty ? remainder : "\(newNorm)/\(remainder)"
        }
        return norm
    }
}

struct BookItem: Identifiable, Equatable {
    var id: String
    var title: String
    var author: String = "未知作者"
    var format: BookFormat
    var contentType: BookContentType = .TEXT
    var localPath: String
    var coverPath: String? = nil
    var tags: [String] = []
    var folderPath: String = ""
    var lastChapterIndex: Int = 0
    var lastCharOffset: Int = 0
    var lastPageIndex: Int = 0
    var lastReadTime: Int64 = BookItem.nowMs()
    var addedTime: Int64 = BookItem.nowMs()
    var sourceFileName: String = ""
    var fileSizeBytes: Int64 = 0
    var contentHash: String = ""
    var readingProgress: Float = 0
    var isRead: Bool = false
    var hasStartedReading: Bool = false

    var isMarkedOrFinishedRead: Bool {
        isRead || readingProgress >= 0.99
    }

    var isInProgress: Bool {
        !isMarkedOrFinishedRead && (hasStartedReading || readingProgress > 0)
    }

    var isUnread: Bool {
        !isMarkedOrFinishedRead && !isInProgress
    }

    var displayProgressPercent: Int {
        min(98, max(1, Int(readingProgress * 100.0)))
    }

    static func nowMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000.0)
    }
}

struct BatchImportResult: Equatable {
    var importedCount: Int
    var skippedDuplicateCount: Int
    var unsupportedCount: Int
    var failedCount: Int
    var lastImportedTitle: String? = nil
    /// Whether some of the failed books could not be put on the shelf.
    var shelfNotSaved: Bool = false
}

struct LocalFontItem: Identifiable, Equatable {
    var id: String { pathOrUri }
    var displayName: String
    var pathOrUri: String
    var sourceLabel: String
}

struct Chapter: Identifiable, Equatable {
    var id: Int { index }
    var index: Int
    var title: String
    var content: String
}

struct ParsedBook {
    var title: String
    var author: String
    var chapters: [Chapter]
    var coverBytes: Data? = nil
    var contentType: BookContentType = .TEXT
}

struct BookmarkItem: Identifiable, Equatable {
    var id: String
    var bookId: String
    var chapterIndex: Int
    var chapterTitle: String
    var charOffset: Int
    var preview: String
    var createdAt: Int64 = BookItem.nowMs()
}

struct SearchHit: Identifiable, Equatable {
    var id: String { "\(chapterIndex)-\(charOffset)" }
    var chapterIndex: Int
    var chapterTitle: String
    var charOffset: Int
    var snippet: String
}

enum WritingMode: String, Codable, CaseIterable {
    case HORIZONTAL
    case VERTICAL

    var label: String {
        switch self {
        case .HORIZONTAL: return "橫排"
        case .VERTICAL: return "直排"
        }
    }
}

enum DualPageMode: String, Codable, CaseIterable {
    case AUTO
    case SINGLE
    case DUAL

    var label: String {
        switch self {
        case .AUTO: return "自動雙頁"
        case .SINGLE: return "強制單頁"
        case .DUAL: return "強制左右雙頁"
        }
    }
}

enum PageTurnAnimation: String, Codable, CaseIterable {
    case SIMULATION
    case SLIDE
    case NONE

    var label: String {
        switch self {
        case .SIMULATION: return "仿真翻頁"
        case .SLIDE: return "左右滑動"
        case .NONE: return "無動畫"
        }
    }
}

enum ChineseConvertMode: String, Codable, CaseIterable {
    case ORIGINAL
    case TO_TRADITIONAL_TW
    case TO_SIMPLIFIED

    var label: String {
        switch self {
        case .ORIGINAL: return "原文"
        case .TO_TRADITIONAL_TW: return "轉繁體(台灣)"
        case .TO_SIMPLIFIED: return "轉簡體"
        }
    }
}

enum AppThemeMode: String, Codable, CaseIterable, Identifiable {
    case SYSTEM
    case LIGHT
    case DARK

    var id: String { rawValue }

    var label: String {
        switch self {
        case .SYSTEM: return "跟隨系統"
        case .LIGHT: return "淺色主題"
        case .DARK: return "深色主題"
        }
    }
}

enum ReaderTheme: String, Codable, CaseIterable, Identifiable {
    case SYSTEM
    case DAY
    case NIGHT
    case SEPIA
    case PAPER
    case PAPER_SEPIA
    case EINK

    var id: String { rawValue }

    var label: String {
        switch self {
        case .SYSTEM: return "跟隨系統"
        case .DAY: return "淺色主題"
        case .NIGHT: return "深色主題"
        case .SEPIA: return "護眼米黃"
        case .PAPER: return "紙質米白"
        case .PAPER_SEPIA: return "紙質米黃"
        case .EINK: return "電子紙高對比"
        }
    }

    var bgUIColor: UIColor {
        switch self {
        case .SYSTEM, .DAY: return UIColor(hex: 0xFAF8F5)
        case .SEPIA, .PAPER_SEPIA: return UIColor(hex: 0xF5EFE0)
        case .PAPER: return UIColor(hex: 0xF1EDE3)
        case .NIGHT: return UIColor(hex: 0x111415)
        case .EINK: return UIColor(hex: 0xFFFFFF)
        }
    }

    var textUIColor: UIColor {
        switch self {
        case .SYSTEM, .DAY: return UIColor(hex: 0x1B1F1E)
        case .SEPIA, .PAPER_SEPIA: return UIColor(hex: 0x3B2F23)
        case .PAPER: return UIColor(hex: 0x26211B)
        case .NIGHT: return UIColor(hex: 0xE3E6E5)
        case .EINK: return UIColor(hex: 0x000000)
        }
    }

    var subTextUIColor: UIColor {
        switch self {
        case .SYSTEM, .DAY: return UIColor(hex: 0x575E5C)
        case .SEPIA: return UIColor(hex: 0x756452)
        case .PAPER: return UIColor(hex: 0x5E5549)
        case .PAPER_SEPIA: return UIColor(hex: 0x6A5948)
        case .NIGHT: return UIColor(hex: 0x9AA3A1)
        case .EINK: return UIColor(hex: 0x222222)
        }
    }

    var pageBackUIColor: UIColor {
        switch self {
        case .SYSTEM, .DAY: return UIColor(hex: 0xEAE5DC)
        case .SEPIA: return UIColor(hex: 0xE6DAC2)
        case .PAPER: return UIColor(hex: 0xE5DFD2)
        case .PAPER_SEPIA: return UIColor(hex: 0xEAE0CA)
        case .NIGHT: return UIColor(hex: 0x212729)
        case .EINK: return UIColor(hex: 0xFFFFFF)
        }
    }

    var bgSwiftUIColor: Color { Color(uiColor: bgUIColor) }
    var textSwiftUIColor: Color { Color(uiColor: textUIColor) }

    var isPaper: Bool {
        self == .PAPER || self == .PAPER_SEPIA
    }

    var isDark: Bool {
        self == .NIGHT
    }
}

enum ComicSpreadMath {
    /// Returns (firstPageIndex, secondPageIndex).
    /// When `offsetPlusOne` is true ("加一" mode), page 0 (cover) is shown solo `(0, nil)`,
    /// and subsequent spreads pair odd-even indices `(1, 2), (3, 4), ...`.
    static func spreadIndices(
        startIdx: Int,
        totalPages: Int,
        isDualPage: Bool,
        offsetPlusOne: Bool = false
    ) -> (Int, Int?)? {
        guard totalPages > 0 && startIdx >= 0 && startIdx < totalPages else { return nil }
        if !isDualPage { return (startIdx, nil) }
        if offsetPlusOne && startIdx == 0 { return (0, nil) }
        let second = (startIdx + 1 < totalPages) ? (startIdx + 1) : nil
        return (startIdx, second)
    }

    static func nextStartIndex(
        currentIdx: Int,
        totalPages: Int,
        isDualPage: Bool,
        offsetPlusOne: Bool = false
    ) -> Int? {
        guard totalPages > 0 else { return nil }
        if !isDualPage {
            let candidate = currentIdx + 1
            return (candidate >= 0 && candidate < totalPages) ? candidate : nil
        }
        if offsetPlusOne && currentIdx == 0 {
            return totalPages > 1 ? 1 : nil
        }
        let candidate = currentIdx + 2
        return (candidate >= 0 && candidate < totalPages) ? candidate : nil
    }

    static func prevStartIndex(
        currentIdx: Int,
        totalPages: Int,
        isDualPage: Bool,
        offsetPlusOne: Bool = false
    ) -> Int? {
        guard totalPages > 0 && currentIdx > 0 else { return nil }
        if !isDualPage { return currentIdx - 1 }
        if offsetPlusOne && currentIdx == 1 { return 0 }
        return max(offsetPlusOne ? 1 : 0, currentIdx - 2)
    }

    static func alignIndex(
        rawIdx: Int,
        totalPages: Int,
        isDualPage: Bool,
        offsetPlusOne: Bool
    ) -> Int {
        guard totalPages > 0 else { return 0 }
        let idx = min(totalPages - 1, max(0, rawIdx))
        guard isDualPage && totalPages > 1 else { return idx }
        if !offsetPlusOne {
            return (idx / 2) * 2
        } else {
            return idx == 0 ? 0 : (idx % 2 == 1 ? idx : max(1, idx - 1))
        }
    }

    static func toggleOffsetPageIndex(
        currentIdx: Int,
        totalPages: Int,
        newOffsetPlusOne: Bool
    ) -> Int {
        guard totalPages > 1 else { return 0 }
        let clamped = min(totalPages - 1, max(0, currentIdx))
        if newOffsetPlusOne {
            if clamped == 0 { return 1 }
            return (clamped % 2 == 0) ? min(totalPages - 1, clamped + 1) : clamped
        } else {
            if clamped == 0 { return 0 }
            return (clamped % 2 == 1) ? max(0, clamped - 1) : clamped
        }
    }

    static func shiftSinglePage(currentIdx: Int, totalPages: Int, delta: Int) -> Int {
        guard totalPages > 0 else { return 0 }
        return min(totalPages - 1, max(0, currentIdx + delta))
    }
}

enum TapAction: String, Codable, CaseIterable {
    case PREV_PAGE
    case NEXT_PAGE
    case TOGGLE_MENU

    var label: String {
        switch self {
        case .PREV_PAGE: return "上一頁"
        case .NEXT_PAGE: return "下一頁"
        case .TOGGLE_MENU: return "選單"
        }
    }
}

struct ReaderSettings: Equatable {
    var writingMode: WritingMode = .VERTICAL
    var verticalNaturalSwipe: Bool = true
    var dualPageMode: DualPageMode = .AUTO
    var showSpineShadow: Bool = true
    var pageTurnAnimation: PageTurnAnimation = .SIMULATION
    var eInkMode: Bool = false
    var appThemeMode: AppThemeMode = .SYSTEM
    var theme: ReaderTheme = .SYSTEM
    var fontSizeSp: Float = 20
    var fontBold: Bool = false
    var letterSpacingEm: Float = 0.04
    var lineSpacingMultiplier: Float = 1.65
    var paragraphSpacingEm: Float = 0.45
    var paragraphIndentChars: Int = 2
    var marginHorizontalDp: Float = 20
    var marginVerticalDp: Float = 24
    var customFontPath: String? = nil
    var customFontName: String? = nil
    var customFontFolderBookmark: String? = nil
    var chineseConvertMode: ChineseConvertMode = .ORIGINAL
    var volumeKeyPageTurn: Bool = true
    var comicRtl: Bool = true
    var pdfAutoCrop: Bool = false
    var pdfReflowMode: Bool = false
    var pdfNightInvert: Bool = false
    var shelfSortField: ShelfSortField = .ADDED_TIME
    var shelfSortAscending: Bool = false
    var shelfCoverSize: ShelfCoverSize = .STANDARD
    var tapZones: [TapAction] = ReaderSettings.defaultVerticalTapZones()

    func isEffectiveDarkTheme(systemDark: Bool = false) -> Bool {
        if eInkMode { return false }
        switch appThemeMode {
        case .SYSTEM: return systemDark
        case .LIGHT: return false
        case .DARK: return true
        }
    }

    func resolveReaderTheme(systemDark: Bool = false) -> ReaderTheme {
        if eInkMode { return .EINK }
        switch theme {
        case .SYSTEM, .EINK:
            return isEffectiveDarkTheme(systemDark: systemDark) ? .NIGHT : .DAY
        default:
            return theme
        }
    }

    func togglingEInk(_ enabled: Bool) -> ReaderSettings {
        var copy = self
        copy.eInkMode = enabled
        if enabled {
            copy.theme = .EINK
        } else if copy.theme == .EINK {
            switch copy.appThemeMode {
            case .SYSTEM: copy.theme = .SYSTEM
            case .LIGHT: copy.theme = .DAY
            case .DARK: copy.theme = .NIGHT
            }
        }
        return copy
    }

    func applyingReaderTheme(_ newTheme: ReaderTheme) -> ReaderSettings {
        var copy = self
        copy.theme = newTheme
        copy.eInkMode = (newTheme == .EINK)
        return copy
    }

    func applyingAppTheme(_ newMode: AppThemeMode, eInk: Bool = false) -> ReaderSettings {
        var copy = self
        let modeChanged = (newMode != self.appThemeMode)
        copy.appThemeMode = newMode
        copy.eInkMode = eInk
        if eInk {
            copy.theme = .EINK
        } else if modeChanged || (copy.theme != .SEPIA && !copy.theme.isPaper) {
            switch newMode {
            case .SYSTEM: copy.theme = .SYSTEM
            case .LIGHT: copy.theme = .DAY
            case .DARK: copy.theme = .NIGHT
            }
        }
        return copy
    }

    var effectiveTheme: ReaderTheme {
        resolveReaderTheme(systemDark: false)
    }

    var preferredSwiftUIColorScheme: ColorScheme? {
        if eInkMode { return .light }
        switch appThemeMode {
        case .SYSTEM: return nil
        case .LIGHT: return .light
        case .DARK: return .dark
        }
    }

    var readerPreferredColorScheme: ColorScheme? {
        if eInkMode { return .light }
        switch theme {
        case .SYSTEM: return preferredSwiftUIColorScheme
        case .NIGHT: return .dark
        case .DAY, .SEPIA, .PAPER, .PAPER_SEPIA, .EINK: return .light
        }
    }

    var effectiveAnimation: PageTurnAnimation {
        eInkMode ? .NONE : pageTurnAnimation
    }

    var effectiveSpineShadow: Bool {
        showSpineShadow && !eInkMode
    }

    static func defaultHorizontalTapZones() -> [TapAction] {
        [
            .PREV_PAGE, .TOGGLE_MENU, .NEXT_PAGE,
            .PREV_PAGE, .TOGGLE_MENU, .NEXT_PAGE,
            .PREV_PAGE, .NEXT_PAGE,   .NEXT_PAGE
        ]
    }

    static func defaultVerticalTapZones() -> [TapAction] {
        [
            .NEXT_PAGE, .TOGGLE_MENU, .PREV_PAGE,
            .NEXT_PAGE, .TOGGLE_MENU, .PREV_PAGE,
            .NEXT_PAGE, .NEXT_PAGE,   .PREV_PAGE
        ]
    }
}

extension UIColor {
    convenience init(hex: UInt32, alpha: CGFloat = 1.0) {
        let r = CGFloat((hex >> 16) & 0xFF) / 255.0
        let g = CGFloat((hex >> 8) & 0xFF) / 255.0
        let b = CGFloat(hex & 0xFF) / 255.0
        self.init(red: r, green: g, blue: b, alpha: alpha)
    }

    var relativeLuminance: CGFloat {
        var r: CGFloat = 0
        var g: CGFloat = 0
        var b: CGFloat = 0
        var a: CGFloat = 0
        getRed(&r, green: &g, blue: &b, alpha: &a)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}
