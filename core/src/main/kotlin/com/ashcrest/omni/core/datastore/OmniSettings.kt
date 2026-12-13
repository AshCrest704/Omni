package com.ashcrest.omni.core.datastore

/**
 * 用户设置的数据模型。
 *
 * ## 设计约束
 *
 * 1. 全部字段有明确默认值 —— 首次启动不需要「初始化写入」，
 *    读不到就用默认，避免首启时 DataStore 文件还没建立导致的空态。
 * 2. 枚举以 `String` 形式落盘（见 [ThemeMode] 等），
 *    **不要**存 `ordinal`：一旦枚举顺序调整，老用户的设置会错位。
 * 3. 新增字段只需加属性 + 在 [SettingsRepository] 里加 key，
 *    不需要迁移脚本。
 */
data class OmniSettings(
    // ---- 下载 ----
    /**
     * 下载任务并发数。语义三档：
     * - `0`：智能 —— 由下载器按任务数与机型自行决定（默认）
     * - `-1`：无限制 —— 排队任务全部开始；下载器内部仍收敛到安全上限（16），
     *   不是真的开无限个线程
     * - `> 0`：具体并发任务数（1..6）
     */
    val concurrency: Int = 0,
    /** 单文件分片线程数。`0` = 智能，其余为 1..16 的具体分片数 */
    val threadsPerFile: Int = 0,
    /** 是否优先交给系统下载器（大文件） */
    val preferSystemDownloader: Boolean = false,
    /** 自定义下载目录（SAF tree uri）；空串 = 用默认目录 `Omni/Download` */
    val customDownloadTreeUri: String = "",

    // ---- 下载内容默认勾选 ----
    val defaultDownloadVideo: Boolean = true,
    val defaultDownloadImage: Boolean = true,
    val defaultDownloadLive: Boolean = true,
    /** 音频默认**不下载**：多数场景只需要视频/图 */
    val defaultDownloadAudio: Boolean = false,

    // ---- 文件名 ----
    /** 是否用作品文案作文件名；false 则用「平台_作品ID」 */
    val useTitleAsFileName: Boolean = true,
    /** 是否按「平台/作者」建子目录 */
    val groupByPlatformAuthor: Boolean = false,

    // ---- 通知与剪贴板 ----
    val notifyProgress: Boolean = true,
    val notifyResult: Boolean = true,
    /**
     * 是否已经**主动申请过**通知权限。
     *
     * 只用来抑制「首次启动申请」这一次性动作，不表示权限当前是否授予 ——
     * 后者必须每次用 `NotificationManagerCompat.areNotificationsEnabled()` 现查：
     * 用户随时可能在系统设置里关掉，落盘的布尔值会过期。
     *
     * 用户从设置页开关主动触发申请时也置 true：已经明确表达过意图，
     * 下次冷启动不该再弹一次系统对话框。
     */
    val notificationAsked: Boolean = false,
    /** 打开应用时自动读取剪贴板（仅在用户主动进入首页时） */
    val autoReadClipboard: Boolean = false,

    // ---- 外观 ----
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /**
     * Monet 动态取色。
     *
     * **默认关闭**。原因：
     * 1. 动态取色的结果由壁纸决定，用户无法预期，首次进入时容易觉得「配色奇怪」
     * 2. 部分 OEM 的取色实现会把强调色拉到极低饱和，导致主按钮与背景对比不足
     * 3. 关闭时用 Miuix 的静态配色，观感稳定且与 HyperOS 一致
     *
     * 需要时用户可在「主题 → 主题设置 → Monet 动态色彩」里手动开启。
     */
    val useMonet: Boolean = false,
    val monetAccent: Int = 0,
    val monetPaletteStyle: String = "TonalSpot",
    val monetColorSpec: String = "Spec2025",
    val pureBlack: Boolean = false,
    val uiScale: Float = 1f,
    /** 是否启用玻璃/模糊材质 */
    val blurEnabled: Boolean = true,

    // ---- 交互 ----
    val predictiveBack: Boolean = true,
    val edgeBackGesture: Boolean = true,
    val pagerInterceptionMode: String = "Default",
    val bottomBarStyle: String = "Glass",

    // ---- 转换 ----
    /** 转换产物目录（SAF tree uri）；空串 = 与源文件同目录 */
    val convertOutputTreeUri: String = "",
    /** 转换完成后是否保留源文件 */
    val convertKeepSource: Boolean = true,
    /** 转换并发数 */
    val convertConcurrency: Int = 1,
)

/** 深浅模式 */
enum class ThemeMode(val storage: String, val label: String) {
    SYSTEM("system", "跟随系统"),
    LIGHT("light", "浅色"),
    DARK("dark", "深色"),
    ;

    companion object {
        fun fromStorage(value: String?): ThemeMode =
            entries.firstOrNull { it.storage == value } ?: SYSTEM
    }
}

/**
 * 下载器选择。
 */
enum class DownloaderKind(val storage: String, val label: String) {
    /** 自建下载引擎（分片、断点续传、进度聚合） */
    BUILTIN("builtin", "内置下载器"),

    /** 系统 DownloadManager（省电，但请求头受限） */
    SYSTEM("system", "系统下载器"),
    ;

    companion object {
        fun fromStorage(value: String?): DownloaderKind =
            entries.firstOrNull { it.storage == value } ?: BUILTIN
    }
}

/**
 * 清晰度偏好。
 */
enum class QualityPreference(val storage: String, val label: String) {
    HIGHEST("highest", "最高清晰度"),
    P1080("1080", "优先 1080P"),
    P720("720", "优先 720P"),
    SMALLEST("smallest", "最小体积"),
    ;

    companion object {
        fun fromStorage(value: String?): QualityPreference =
            entries.firstOrNull { it.storage == value } ?: HIGHEST
    }
}
