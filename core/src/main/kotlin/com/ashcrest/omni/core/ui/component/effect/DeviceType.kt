// Copyright 2026, compose-miuix-ui contributors
// SPDX-License-Identifier: Apache-2.0
//
// 移植自 Miuix 官方示例：
// example/shared/src/commonMain/kotlin/component/effect/DeviceType.kt
// 仅改包名，逻辑未改动。

package com.ashcrest.omni.core.ui.component.effect

/**
 * 着色器预设的设备形态。
 *
 * OS2 / OS3 背景的四个渐变点位坐标在手机与平板上是两套不同的取值
 * （见 [BgEffectConfig]）：平板屏幕更宽，色斑要铺得更开才不会全部挤在中轴线上。
 */
enum class DeviceType {
    PHONE,
    PAD,
}
