package com.ashcrest.omni.core.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设备身份识别测试。
 *
 * `Build.*` 是 Android API，纯 JVM 测试拿不到真实值 —— 所以这里只测
 * **接受 `String?` 参数的纯函数**（[cleanCodeName] / [resolveCodeName] /
 * [resolveModel] / [combineManufacturerAndModel] / [buildIdentity]）。
 *
 * 覆盖重点是「平台名不能被当成代号展示」和「逐级回退」这两条底线。
 */
class DeviceIdentityTest {

    // ---------------------------------------------------------------- 平台名识别

    @Test
    fun `isPlatformName rejects common placeholders`() {
        // 通用占位 / 模拟器
        assertTrue(isPlatformName("qcom"))
        assertTrue(isPlatformName("generic"))
        assertTrue(isPlatformName("unknown"))
        assertTrue(isPlatformName("emulator"))
        assertTrue(isPlatformName("goldfish"))
        assertTrue(isPlatformName("ranchu"))
        assertTrue(isPlatformName("cuttlefish"))
        assertTrue(isPlatformName(""))
        assertTrue(isPlatformName("   "))
    }

    @Test
    fun `isPlatformName rejects soc model numbers`() {
        // 联发科 / 高通 / 三星 / 海思 / 紫光
        assertTrue(isPlatformName("mt6893"))
        assertTrue(isPlatformName("mt6789"))
        assertTrue(isPlatformName("msm8998"))
        assertTrue(isPlatformName("sm8450"))
        assertTrue(isPlatformName("sdm845"))
        assertTrue(isPlatformName("exynos2100"))
        assertTrue(isPlatformName("kirin9000"))
        assertTrue(isPlatformName("universal2100"))
        assertTrue(isPlatformName("ums512"))
        // 高通平台代号（BOARD 上很常见）
        assertTrue(isPlatformName("kona"))
        assertTrue(isPlatformName("lahaina"))
        assertTrue(isPlatformName("kalama"))
    }

    @Test
    fun `isPlatformName rejects vendor names filled into DEVICE`() {
        assertTrue(isPlatformName("xiaomi"))
        assertTrue(isPlatformName("redmi"))
        assertTrue(isPlatformName("samsung"))
        assertTrue(isPlatformName("google"))
    }

    @Test
    fun `isPlatformName accepts real code names`() {
        assertFalse(isPlatformName("socrates"))
        assertFalse(isPlatformName("fuxi"))
        assertFalse(isPlatformName("marble"))
        assertFalse(isPlatformName("beyond1q"))
        assertFalse(isPlatformName("raven"))
        assertFalse(isPlatformName("oriole"))
        assertFalse(isPlatformName("panther"))
        assertFalse(isPlatformName("umi"))
    }

    // ---------------------------------------------------------------- 代号清洗

    @Test
    fun `cleanCodeName lowercases and trims`() {
        assertEquals("socrates", cleanCodeName("  SOCRATES "))
        assertEquals("beyond1q", cleanCodeName("Beyond1Q"))
    }

    @Test
    fun `cleanCodeName strips region and build variant suffixes`() {
        assertEquals("marble", cleanCodeName("marble_global"))
        assertEquals("fuxi", cleanCodeName("fuxi_cn"))
        assertEquals("raven", cleanCodeName("raven_userdebug"))
        // 叠加后缀也要一次剥干净
        assertEquals("marble", cleanCodeName("marble_global_cn"))
    }

    @Test
    fun `cleanCodeName rejects platform names and blanks`() {
        assertNull(cleanCodeName("qcom"))
        assertNull(cleanCodeName("mt6893"))
        assertNull(cleanCodeName("generic"))
        assertNull(cleanCodeName(null))
        assertNull(cleanCodeName(""))
        assertNull(cleanCodeName("   "))
    }

    @Test
    fun `cleanCodeName rejects values with spaces`() {
        // 含空格的通常是型号被误填进 DEVICE，不是代号
        assertNull(cleanCodeName("REDMI K60 Pro"))
    }

    @Test
    fun `cleanCodeName rejects too short values`() {
        assertNull(cleanCodeName("a"))
        assertNull(cleanCodeName("x_"))
    }

    // ---------------------------------------------------------------- 代号回退链

    @Test
    fun `resolveCodeName prefers DEVICE`() {
        // 小米 / Redmi / POCO：DEVICE 就是真代号
        assertEquals(
            "socrates",
            resolveCodeName(device = "socrates", product = "socrates", board = "kalama"),
        )
        assertEquals(
            "beyond1q",
            resolveCodeName(device = "beyond1q", product = "beyond1q", board = "exynos990"),
        )
        assertEquals(
            "raven",
            resolveCodeName(device = "raven", product = "raven", board = "raviole"),
        )
    }

    @Test
    fun `resolveCodeName falls back to PRODUCT when DEVICE is a platform name`() {
        // 部分厂商把平台名填进 DEVICE —— 这是本任务的核心防御点
        assertEquals(
            "fuxi",
            resolveCodeName(device = "qcom", product = "fuxi", board = "kalama"),
        )
        assertEquals(
            "marble",
            resolveCodeName(device = "mt6893", product = "marble", board = "mt6893"),
        )
        assertEquals(
            "panther",
            resolveCodeName(device = "generic", product = "panther", board = "gs201"),
        )
    }

    @Test
    fun `resolveCodeName falls back to BOARD when DEVICE and PRODUCT are unusable`() {
        assertEquals(
            "socrates",
            resolveCodeName(device = "qcom", product = "generic", board = "socrates"),
        )
        assertEquals(
            "raven",
            resolveCodeName(device = "mt6893", product = " ", board = "raven"),
        )
    }

    @Test
    fun `resolveCodeName returns unknown when every candidate fails`() {
        assertEquals(
            UNKNOWN_LABEL,
            resolveCodeName(device = "qcom", product = "mt6893", board = "generic"),
        )
        assertEquals(UNKNOWN_LABEL, resolveCodeName(device = null, product = null, board = null))
        assertEquals(UNKNOWN_LABEL, resolveCodeName(device = "", product = " ", board = ""))
        // 模拟器：全部是占位名
        assertEquals(
            UNKNOWN_LABEL,
            resolveCodeName(device = "goldfish", product = "sdk", board = "goldfish"),
        )
    }

    @Test
    fun `resolveCodeName skips unusable DEVICE and still cleans fallback`() {
        // 回退到的值同样要清洗（剥区域后缀、转小写）
        assertEquals(
            "marble",
            resolveCodeName(device = "qcom", product = "MARBLE_GLOBAL", board = "kalama"),
        )
    }

    // ---------------------------------------------------------------- 型号

    @Test
    fun `resolveModel prefers Build MODEL when readable`() {
        assertEquals("REDMI K60 Pro", resolveModel("REDMI K60 Pro", null))
        assertEquals("Pixel 7 Pro", resolveModel("Pixel 7 Pro", null))
        // 可读型号不应被营销名覆盖
        assertEquals("REDMI K60 Pro", resolveModel("REDMI K60 Pro", "Redmi K60 Pro"))
    }

    @Test
    fun `resolveModel prefers market name when MODEL is an internal code`() {
        // 小米内部编号 → 让位给营销名
        assertEquals("Redmi K60 Pro", resolveModel("22127RK46C", "Redmi K60 Pro"))
        assertEquals("Redmi K30 Pro", resolveModel("M2001J11C", "Redmi K30 Pro"))
    }

    @Test
    fun `resolveModel keeps internal code when market name is absent`() {
        assertEquals("22127RK46C", resolveModel("22127RK46C", null))
        assertEquals("22127RK46C", resolveModel("22127RK46C", "  "))
    }

    @Test
    fun `resolveModel cleans whitespace and quotes`() {
        assertEquals("Redmi K60 Pro", resolveModel("  Redmi   K60   Pro  ", null))
        assertEquals("Pixel 7", resolveModel("\"Pixel 7\"", null))
    }

    @Test
    fun `resolveModel returns unknown when everything is empty`() {
        assertEquals(UNKNOWN_LABEL, resolveModel(null, null))
        assertEquals(UNKNOWN_LABEL, resolveModel("", ""))
        assertEquals(UNKNOWN_LABEL, resolveModel("unknown", null))
    }

    @Test
    fun `looksLikeInternalModelCode detects xiaomi style codes`() {
        assertTrue(looksLikeInternalModelCode("22127RK46C"))
        assertTrue(looksLikeInternalModelCode("23013RK75C"))
        assertTrue(looksLikeInternalModelCode("M2001J11C"))
        assertFalse(looksLikeInternalModelCode("REDMI K60 Pro"))
        assertFalse(looksLikeInternalModelCode("SM-G991B"))
        assertFalse(looksLikeInternalModelCode(""))
    }

    // ---------------------------------------------------------------- 制造商

    @Test
    fun `cleanManufacturer normalizes uniform case`() {
        assertEquals("Xiaomi", cleanManufacturer("XIAOMI"))
        assertEquals("Xiaomi", cleanManufacturer("xiaomi"))
        assertEquals("Samsung", cleanManufacturer("  SAMSUNG  "))
        // 混合大小写（品牌本来的写法）原样保留
        assertEquals("OnePlus", cleanManufacturer("OnePlus"))
        assertEquals("Xiaomi", cleanManufacturer("Xiaomi"))
    }

    @Test
    fun `cleanManufacturer rejects blanks and placeholders`() {
        assertNull(cleanManufacturer(null))
        assertNull(cleanManufacturer(""))
        assertNull(cleanManufacturer("unknown"))
        assertNull(cleanManufacturer("UNKNOWN"))
    }

    // ---------------------------------------------------------------- 厂商 + 型号去重

    @Test
    fun `combineManufacturerAndModel does not duplicate when model contains maker`() {
        // 型号里已经带了厂商名 —— 不要变成「Xiaomi Xiaomi 14 Pro」
        assertEquals("Xiaomi 14 Pro", combineManufacturerAndModel("Xiaomi", "Xiaomi 14 Pro"))
        assertEquals(
            "REDMI K60 Pro",
            combineManufacturerAndModel("Xiaomi", "REDMI K60 Pro"),
        )
        // 大小写 / 分隔符不同也算重复
        assertEquals(
            "Redmi Note 12",
            combineManufacturerAndModel("redmi", "Redmi Note 12"),
        )
    }

    @Test
    fun `combineManufacturerAndModel prefixes terse codes`() {
        assertEquals(
            "Samsung SM-G991B",
            combineManufacturerAndModel("Samsung", "SM-G991B"),
        )
        assertEquals(
            "Xiaomi 22127RK46C",
            combineManufacturerAndModel("Xiaomi", "22127RK46C"),
        )
    }

    @Test
    fun `combineManufacturerAndModel degrades gracefully`() {
        assertEquals("Xiaomi", combineManufacturerAndModel("Xiaomi", null))
        assertEquals("Pixel 7", combineManufacturerAndModel(null, "Pixel 7"))
        assertEquals(UNKNOWN_LABEL, combineManufacturerAndModel(null, null))
        assertEquals(UNKNOWN_LABEL, combineManufacturerAndModel("", "  "))
        // 制造商是「未知」占位值时不应被拼进结果
        assertEquals(
            "22127RK46C",
            combineManufacturerAndModel(UNKNOWN_LABEL, "22127RK46C"),
        )
    }

    // ---------------------------------------------------------------- 整体组装

    @Test
    fun `buildIdentity assembles redmi k60 pro`() {
        // 典型小米 HyperOS 取值
        val identity = buildIdentity(
            device = "socrates",
            product = "socrates",
            board = "kalama",
            model = "22127RK46C",
            manufacturer = "XIAOMI",
            brand = "Redmi",
            marketName = "Redmi K60 Pro",
        )
        assertEquals("socrates", identity.codeName)
        assertEquals("Redmi K60 Pro", identity.model)
        assertEquals("Xiaomi", identity.manufacturer)
        assertEquals("Redmi K60 Pro", identity.displayModel)
        assertTrue(identity.hasCodeName)
    }

    @Test
    fun `buildIdentity falls back to brand for manufacturer`() {
        val identity = buildIdentity(
            device = "fuxi",
            product = "fuxi",
            board = "kalama",
            model = "Xiaomi 13",
            manufacturer = "",
            brand = "Xiaomi",
            marketName = "",
        )
        assertEquals("Xiaomi", identity.manufacturer)
        // 型号已含厂商名，不重复
        assertEquals("Xiaomi 13", identity.displayModel)
    }

    @Test
    fun `buildIdentity reports unknown for emulator`() {
        val identity = buildIdentity(
            device = "goldfish",
            product = "sdk_gphone64_x86_64",
            board = "goldfish_x86_64",
            model = "sdk_gphone64_x86_64",
            manufacturer = "Google",
            brand = "google",
            marketName = "",
        )
        assertEquals(UNKNOWN_LABEL, identity.codeName)
        assertFalse(identity.hasCodeName)
    }

    @Test
    fun `buildIdentity reports unknown when nothing is available`() {
        val identity = buildIdentity(
            device = null,
            product = null,
            board = null,
            model = null,
            manufacturer = null,
            brand = null,
            marketName = null,
        )
        assertEquals(UNKNOWN_LABEL, identity.codeName)
        assertEquals(UNKNOWN_LABEL, identity.model)
        assertEquals(UNKNOWN_LABEL, identity.manufacturer)
        assertEquals(UNKNOWN_LABEL, identity.displayModel)
        assertFalse(identity.hasCodeName)
    }

    @Test
    fun `displayModel prefixes manufacturer for terse samsung model`() {
        val identity = buildIdentity(
            device = "beyond1q",
            product = "beyond1q",
            board = "exynos990",
            model = "SM-G991B",
            manufacturer = "samsung",
            brand = "samsung",
            marketName = "",
        )
        assertEquals("beyond1q", identity.codeName)
        assertEquals("Samsung SM-G991B", identity.displayModel)
    }
}
