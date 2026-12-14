package com.ashcrest.omni.app

import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavKey

/**
 * 应用路由。
 *
 * ## 为什么基类那行 `@Serializable` 不能删
 *
 * 整个 back stack 通过多态序列化持久化（进程死亡后恢复）。
 * 若 `sealed interface` 本身没有 `@Serializable`，运行时恢复时会抛
 * `SerializationException`，表现为「后台被杀后重进应用白屏」。
 *
 * ## 一级页 vs 二级页
 *
 * [Main] 是唯一的**一级页**容器：内部用 `HorizontalPager` 承载 4 个 Tab，
 * 底栏也画在它里面。二级页是独立路由，压栈时连底栏一起被覆盖。
 */
@Serializable
sealed interface Route : NavKey {

    /** 一级页：媒体 / 下载 / 转换 / 设置 四个 Tab */
    @Serializable
    data object Main : Route

    /** 主题设置（二级页）：深浅模式配图 / 跟随系统 / Monet / 界面分类 */
    @Serializable
    data object ThemeSettings : Route

    /** 关于（二级页） */
    @Serializable
    data object About : Route

    /** 默认下载内容（二级页）：视频 / 图片 / 实况动图 / 音频 */
    @Serializable
    data object DefaultContent : Route

    /**
     * 转换记录（二级页）。
     *
     * 原先转换记录是转换页底部的一张卡片 + 列表，把「选文件 → 选格式 → 开始转换」
     * 这个主流程挤到很上面。现在独立成二级页：逻辑与布局对齐下载页
     * （同款卡片 UI、同样通过顶栏右上角按钮进入），但**没有 TabRow**
     * （记录只有一种列表，不需要筛选）。
     *
     * 备注：原来的 [ConvertSettings] 二级页已删除 —— 它只剩「输出位置」一项，
     * 已移到设置主页的「转换格式后保存到」下拉行。
     */
    @Serializable
    data object ConvertRecords : Route

    /** 后台与权限（二级页） */
    @Serializable
    data object BackgroundSettings : Route

    /**
     * 下载任务中心（二级页）。
     *
     * 曾经是一级页（底栏第三个 Tab）。改为二级页的原因：媒体页右上角已有下载入口，
     * 底栏再放一个属于重复；去掉后底栏只剩 3 个 Tab，胶囊可以收得更短更精致。
     */
    @Serializable
    data object Downloads : Route
}

/**
 * 一级页的 Tab 目的地。
 *
 * 与 [Route] 刻意分开：Tab 是 pager 身份（不压栈），
 * 路由是栈身份（压栈）。混用会导致「点底栏也压栈」，
 * 返回键行为立刻变得不可预测。
 *
 * ## 枚举名 vs 显示名
 *
 * `HOME` 这个枚举内部名保留不改（避免牵扯 pager 索引、持久化与全部 `when` 分支）；
 * 但 [label] 是**面向用户**的显示名，已经改成「媒体」——底栏 / Rail / iOS 底栏
 * 三处都直接读 `label`，所以一处改动全部跟随。
 * 若以后要改枚举名，注意 `Destination.HOME.ordinal` 被用作 pager 索引。
 */
enum class Destination(
    val label: String,
) {
    HOME("媒体"),
    CONVERT("转换"),
    SETTINGS("设置"),
}
