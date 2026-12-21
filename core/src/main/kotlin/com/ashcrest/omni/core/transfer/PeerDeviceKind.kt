package com.ashcrest.omni.core.transfer

/**
 * 附近设备的类型（仅用于列表展示时的图标/称谓选择）。
 *
 * 来源是 mDNS 广播里的设备名与可选 `t` 字段；广播是自称的，
 * **不作为身份/信任依据**（信任仍由 TLS 指纹核对保证）。
 */
enum class PeerDeviceKind(val label: String) {
    PHONE("手机"),
    FLIP_PHONE("折叠屏手机"),
    IPHONE("iPhone"),
    TABLET("平板"),
    COMPUTER("电脑"),
    UNKNOWN("设备"),
    ;

    /** 需求规定：附近设备只读取手机、平板与电脑（未知类型不显示）。 */
    val isListed: Boolean
        get() = this != UNKNOWN
}

/**
 * 根据设备名 / 广播属性推断设备类型。
 *
 * 判定顺序：显式声明的 `kind`（若有）→ 设备名关键词。
 * 不认识的返回 UNKNOWN（列表中不显示，避免混入电视、打印机等）。
 */
fun classifyPeerDevice(deviceName: String, declaredKind: String? = null): PeerDeviceKind {
    declaredKind?.trim()?.lowercase()?.let { k ->
        when (k) {
            "phone" -> return PeerDeviceKind.PHONE
            "flip", "flipphone", "fold", "foldable" -> return PeerDeviceKind.FLIP_PHONE
            "iphone", "ios" -> return PeerDeviceKind.IPHONE
            "tablet", "pad", "ipad" -> return PeerDeviceKind.TABLET
            "computer", "pc", "mac", "macbook", "desktop", "laptop", "windows", "win" ->
                return PeerDeviceKind.COMPUTER
        }
    }
    val n = deviceName.trim().lowercase()
    if (n.isEmpty()) return PeerDeviceKind.UNKNOWN
    // 折叠屏 / Flip（含国内拼音与机型名）
    if (listOf("flip", "fold", "magic v", "find n").any { n.contains(it) } ||
        listOf("折叠", "小折叠").any { n.contains(it) }
    ) return PeerDeviceKind.FLIP_PHONE
    // iPhone / iPad
    if (n.contains("iphone")) return PeerDeviceKind.IPHONE
    if (n.contains("ipad")) return PeerDeviceKind.TABLET
    // 电脑
    if (listOf(
            "macbook", "windows", "-pc", "pc-", "desktop", "laptop", "电脑", "笔记本", "computer",
        ).any { n.contains(it) } || n == "pc" || n == "mac" || n == "macos"
    ) return PeerDeviceKind.COMPUTER
    // 平板
    // 「三星 Galaxy Tab S9」这类命名里只有独立的 `tab` 一词，不能简单 contains("tab")
    // （否则 "table"/"tabby" 之类也会命中）；用词边界匹配。
    if (listOf("pad", "tablet", "平板").any { n.contains(it) } ||
        TAB_WORD.containsMatchIn(n)
    ) return PeerDeviceKind.TABLET
    // 普通手机
    if (listOf(
            "phone", "android", "pixel", "galaxy", "mi ", "redmi", "xiaomi", "oppo", "vivo",
            "honor", "huawei", "oneplus", "realme", "meizu", "手机", "omni android",
        ).any { n.contains(it) }
    ) return PeerDeviceKind.PHONE
    return PeerDeviceKind.UNKNOWN
}

/** 独立的「Tab」单词（三星平板命名），避免 "table" 之类误命中。 */
private val TAB_WORD = Regex("(^|[^a-z])tab([^a-z]|$)")
