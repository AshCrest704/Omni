package com.ashcrest.omni.core.ui.component

/**
 * 悬浮底栏样式。
 *
 * ## 为什么用 `String` 落盘而不是 `ordinal`
 *
 * 与 [com.ashcrest.omni.core.datastore.ThemeMode] 等一致：枚举顺序调整时
 * 老用户设置不会错位。`storage` 字段是 DataStore 里的字面量。
 *
 * ## 为什么 DEFAULT 的 storage 是 "Glass" 而不是 "default"
 *
 * 存量用户的 DataStore 里已经存了 `"Glass"`（旧代码的默认值）。
 * 若把 storage 改成 `"default"`，这些用户的设置会读不出来、被回落成默认值，
 * 语义上没错但会让「用户主动选过 Glass」与「从未设置过」不可区分。
 * 保持 `"Glass"` 让老值继续命中。
 *
 * @param storage DataStore 中的落盘字面量
 * @param label 设置页下拉里显示的中文名
 */
enum class BottomBarStyle(val storage: String, val label: String) {
    /** HyperOS / Miuix 风格玻璃底栏（现有 `GlassNavigationBar`） */
    DEFAULT("Glass", "HyperOS 玻璃"),

    /** iOS 液态玻璃底栏（移植自 Mishka 的 `IosLiquidGlassNavigationBar`） */
    IOS("iOS", "iOS 液态玻璃"),
    ;

    companion object {
        /** 未知值一律回落到 [DEFAULT]，不抛异常、不崩。 */
        fun fromStorage(value: String?): BottomBarStyle =
            entries.firstOrNull { it.storage == value } ?: DEFAULT
    }
}
