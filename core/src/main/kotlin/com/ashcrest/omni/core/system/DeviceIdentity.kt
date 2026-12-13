package com.ashcrest.omni.core.system

import android.os.Build

/**
 * 本机「设备代号 + 型号 + 制造商」识别。
 *
 * ## 为什么不能直接把 `Build.DEVICE` 当代号展示
 *
 * `Build.*` 这几个字段在 AOSP 里是「构建变量」，语义由厂商自己填，
 * 同一个字段在不同厂商身上含义完全不同：
 *
 * | 字段 | AOSP 语义 | 实际见到的取值 |
 * |---|---|---|
 * | `Build.DEVICE` | 编译目标的设备名（`TARGET_DEVICE`） | 小米/Redmi/POCO：`socrates`、`fuxi`、`marble`（**真代号**）；三星：`beyond1q`（内部代号）；Pixel：`raven`、`oriole`；但部分厂商填的是**平台名** `qcom` / `mt6893` / `generic` |
 * | `Build.PRODUCT` | 产品名（`TARGET_PRODUCT`） | 通常是「代号 + 区域后缀」，如 `marble_global`、`socrates`；也可能和 `DEVICE` 完全相同 |
 * | `Build.BOARD` | 主板名（`TARGET_BOARD`） | 常是芯片平台代号：`kona`、`lahaina`、`goldfish`、`mt6893` |
 * | `Build.MODEL` | 面向用户的型号（`PRODUCT_MODEL`） | `REDMI K60 Pro`、`SM-G991B`、`22127RK46C`（小米内部编号） |
 * | `Build.MANUFACTURER` | 制造商（`PRODUCT_MANUFACTURER`） | `Xiaomi` / `xiaomi` / `XIAOMI`（大小写不统一，个别 ROM 为空） |
 *
 * 所以识别策略是**逐级回退 + 平台名黑名单**：
 *
 * 1. 代号：`DEVICE` → `PRODUCT` → `BOARD`，每一步都先清洗、再排除平台名；
 * 2. 型号：`MODEL`（若只是内部编号则让位给营销名）→ `ro.product.marketname`；
 * 3. 制造商：`MANUFACTURER` → `ro.product.manufacturer` → `ro.product.brand`；
 * 4. 全部失败才显示「未知」—— **宁可显示未知，也不要给用户看 `qcom`**。
 *
 * 清洗 / 回退全部抽成接受 `String?` 的**纯函数**（[cleanCodeName]、[resolveCodeName]、
 * [resolveModel]、[combineManufacturerAndModel]），这样 JVM 单测不需要 `Build.*`。
 *
 * 关于 `Build.MARKETING_NAME`：**不存在这个字段**（已核对 android-37.2 的
 * `android.jar`，`android.os.Build` 只有 BOARD/BRAND/DEVICE/MANUFACTURER/MODEL/
 * PRODUCT/SOC_* 等）。营销名在部分 ROM 上是系统属性 `ro.product.marketname`
 * （小米 HyperOS / MIUI 常见，如 `Redmi K60 Pro`），因此这里走属性读取。
 */
data class DeviceIdentity(
    /** 设备代号，如 `socrates` / `beyond1q` / `raven`；识别不出为「未知」 */
    val codeName: String,
    /** 面向用户的型号，如 `REDMI K60 Pro`；识别不出为「未知」 */
    val model: String,
    /** 制造商，如 `Xiaomi`；识别不出为「未知」 */
    val manufacturer: String,
) {

    /**
     * 页面展示用的型号文案。
     *
     * 1. 型号本身可读（`REDMI K60 Pro` / `Pixel 7 Pro`）→ 直接展示，
     *    **不再前缀厂商** —— 否则会变成「Xiaomi REDMI K60 Pro」，
     *    与系统设置里显示的型号对不上，用户反而认不出自己的机器；
     * 2. 型号是光秃秃的编号（`SM-G991B` / `22127RK46C`）→ 前缀厂商，
     *    变成「Samsung SM-G991B」「Xiaomi 22127RK46C」，否则一行纯编码毫无意义；
     * 3. 型号缺失 → 退回厂商名；厂商也缺失才是「未知」。
     */
    val displayModel: String
        get() = when {
            model == UNKNOWN_LABEL -> manufacturer
            looksLikeTerseModelCode(model) ->
                combineManufacturerAndModel(manufacturer, model)
            else -> model
        }

    /** 代号是否识别成功（供 UI 决定要不要显示这一行） */
    val hasCodeName: Boolean
        get() = codeName != UNKNOWN_LABEL

    companion object {

        /**
         * 缓存：`Build.*` 是静态字段，本身不贵，但 `SystemProps` 走反射 + IPC，
         * 不要每次重组都读（与 [Vendor] 的做法一致）。
         */
        @Volatile
        private var cached: DeviceIdentity? = null

        /**
         * 读取本机身份。
         *
         * 全程 `runCatching`：个别定制 ROM 的 `Build` 字段可能为 null 甚至
         * 在类初始化时抛异常，识别失败只应退化成「未知」，**绝不能崩溃**。
         */
        fun read(): DeviceIdentity {
            cached?.let { return it }
            val identity = runCatching { readInternal() }
                .getOrElse { DeviceIdentity(UNKNOWN_LABEL, UNKNOWN_LABEL, UNKNOWN_LABEL) }
            cached = identity
            return identity
        }

        private fun readInternal(): DeviceIdentity = buildIdentity(
            device = Build.DEVICE,
            product = Build.PRODUCT,
            board = Build.BOARD,
            model = Build.MODEL,
            // 部分 ROM 的 MANUFACTURER 为空，属性里反而有值
            manufacturer = Build.MANUFACTURER.orEmpty()
                .ifBlank { SystemProps.get("ro.product.manufacturer") },
            brand = SystemProps.get("ro.product.brand"),
            // 营销名：小米 HyperOS / MIUI 上是「Redmi K60 Pro」这类可读名称。
            // 注意这不是 Build.MARKETING_NAME（该字段不存在），而是系统属性。
            marketName = SystemProps.get("ro.product.marketname")
                .ifBlank { SystemProps.get("ro.product.odm.marketname") },
        )

        /** 仅供测试注入 */
        internal fun overrideForTest(identity: DeviceIdentity?) {
            cached = identity
        }
    }
}

// ---------------------------------------------------------------- 纯函数（可 JVM 单测）

/** 识别失败时统一展示的文案 */
internal const val UNKNOWN_LABEL: String = "未知"

/**
 * 平台名 / 占位名黑名单（精确匹配）。
 *
 * 这些值出现在 `DEVICE` / `PRODUCT` / `BOARD` 上时**不是设备代号**，
 * 而是芯片平台、编译目标或模拟器占位符，直接展示只会让用户困惑。
 */
private val PLATFORM_NAME_EXACT: Set<String> = setOf(
    // 通用占位 / 模拟器
    "qcom", "generic", "unknown", "emulator", "goldfish", "ranchu", "qemu",
    "cuttlefish", "cutf", "cutf_cvm", "vbox", "virtual", "aosp", "android",
    "sdk", "sdk_gphone", "sdk_phone", "x86", "x86_64", "arm", "arm64",
    "mainline", "virtio", "msm", "mtk", "mediatek", "exynos", "kirin", "tensor",
    // 高通平台代号（BOARD 上极常见）
    "kona", "lahaina", "kalama", "taro", "waipio", "cape", "pineapple",
    "cliffs", "parrot", "crow", "holi", "blair", "bengal", "khaje", "sun",
    // 厂商名被填进了 DEVICE（廉价方案 ROM 常见），不是代号
    "samsung", "xiaomi", "redmi", "poco", "oppo", "vivo", "huawei", "honor",
    "oneplus", "realme", "meizu", "mblu", "motorola", "nokia", "sony", "lg",
    "htc", "lenovo", "zte", "asus", "google", "transsion", "infinix", "tecno",
    "itel", "nubia", "blackshark",
)

/**
 * 平台名前缀模式。
 *
 * 覆盖各家 SoC 的编号写法：`mt6893`（联发科）、`msm8998` / `sm8450` / `sdm845`
 * （高通）、`exynos2100`、`kirin9000`、`universal2100`（三星平台）、`ums512`（紫光）。
 */
private val PLATFORM_NAME_PREFIXES: List<Regex> = listOf(
    Regex("^mt\\d{3,}"),
    Regex("^mtk"),
    Regex("^msm\\d{3,}"),
    Regex("^sm\\d{4}"),
    Regex("^sdm\\d{3}"),
    Regex("^sdx\\d{2,}"),
    Regex("^qcom"),
    Regex("^exynos\\d*"),
    Regex("^kirin\\d*"),
    Regex("^universal\\d*"),
    Regex("^ums\\d*"),
    Regex("^s5e\\d*"),
    Regex("^generic"),
    Regex("^sdk_"),
    Regex("^emulator"),
    Regex("^goldfish"),
    Regex("^ranchu"),
    Regex("^cuttlefish"),
    Regex("^qemu"),
    Regex("^virtio"),
    Regex("^android"),
)

/** 合法的代号形态：小写字母 / 数字 / 下划线 / 点 / 连字符，不含空格，首尾必须是字母数字 */
private val CODE_NAME_SHAPE: Regex = Regex("^[a-z0-9](?:[a-z0-9._-]*[a-z0-9])?$")

/**
 * 区域 / 构建变体后缀。
 *
 * `PRODUCT` 经常是「代号 + 区域」，如 `marble_global`、`fuxi_cn`。
 * 这些后缀对用户没有意义，展示前剥掉。
 */
private val REGION_SUFFIXES: List<String> = listOf(
    "_global", "_cn", "_in", "_india", "_eea", "_ru", "_id", "_tr", "_jp",
    "_kr", "_tw", "_hk", "_latin", "_sea", "_my", "_th", "_vn", "_ph",
    "_row", "_user", "_userdebug", "_eng", "_64",
)

/**
 * 判断一个值是否是「平台名 / 占位名」。
 *
 * 命中即不可作为代号展示。
 */
internal fun isPlatformName(value: String): Boolean {
    val v = value.trim().lowercase()
    if (v.isEmpty()) return true
    if (v in PLATFORM_NAME_EXACT) return true
    return PLATFORM_NAME_PREFIXES.any { it.containsMatchIn(v) }
}

/**
 * 清洗单个代号候选值。
 *
 * 依次做：去空白 → 转小写（Android 设备代号约定全小写）→ 剥区域后缀 →
 * 形态校验 → 平台名排除。任一步不通过返回 `null`，交给下一个候选。
 */
internal fun cleanCodeName(raw: String?): String? {
    var value = raw?.trim()?.lowercase().orEmpty()
    if (value.isEmpty()) return null
    // 反复剥离，处理 `marble_global_cn` 这类叠加后缀
    var stripped = true
    while (stripped) {
        stripped = false
        for (suffix in REGION_SUFFIXES) {
            if (value.length > suffix.length && value.endsWith(suffix)) {
                value = value.removeSuffix(suffix)
                stripped = true
            }
        }
    }
    // 至少 2 个字符，且不含空格（含空格的通常是型号被误填进 DEVICE）
    if (value.length < 2 || !CODE_NAME_SHAPE.matches(value)) return null
    if (isPlatformName(value)) return null
    return value
}

/**
 * 代号回退链：`DEVICE` → `PRODUCT` → `BOARD`，全部失败返回「未知」。
 *
 * 这是纯函数，参数由调用方从 `Build` / 系统属性取值，方便单测。
 */
internal fun resolveCodeName(device: String?, product: String?, board: String?): String =
    cleanCodeName(device)
        ?: cleanCodeName(product)
        ?: cleanCodeName(board)
        ?: UNKNOWN_LABEL

/**
 * 判断型号是否是「纯内部编号」。
 *
 * 两类：
 * - 小米 / Redmi / POCO：`22127RK46C`、`23013RK75C`（年份 + 项目 + 配置）；
 * - 小米早期：`M2101K9C`、`M2007J3SY`。
 *
 * 这类字符串对用户不可读，若能拿到营销名就应让位。
 */
internal fun looksLikeInternalModelCode(raw: String): Boolean {
    val v = raw.trim().uppercase()
    if (v.isEmpty()) return false
    return Regex("^[0-9]{4,}[A-Z0-9]*$").matches(v) ||
        Regex("^M[0-9]{4}[A-Z0-9]+$").matches(v)
}

/**
 * 判断型号是否是「光秃秃的编号」，用于决定要不要前缀厂商名。
 *
 * 判定：不含空格（含空格的 `REDMI K60 Pro` 已经足够可读），
 * 且**不含小写字母**（`SM-G991B`、`22127RK46C`、`CPH2451` 命中；
 * `Pixel7` 这种带小写的不命中，原样展示即可）。
 */
internal fun looksLikeTerseModelCode(raw: String): Boolean {
    val v = raw.trim()
    if (v.isEmpty() || v.any { it.isWhitespace() }) return false
    if (looksLikeInternalModelCode(v)) return true
    return v.any { it.isDigit() } && v.none { it.isLowerCase() }
}

/**
 * 清洗型号。
 *
 * 去掉首尾空白、把连续空白压成一个、剥掉包裹的引号，并把
 * `unknown` / 空串这类占位值视为无效。
 */
internal fun cleanModel(raw: String?): String? {
    val value = raw?.trim()
        ?.trim('"', '\'', ' ')
        ?.replace(Regex("\\s+"), " ")
        .orEmpty()
    if (value.isEmpty()) return null
    if (value.equals("unknown", ignoreCase = true)) return null
    return value
}

/**
 * 清洗制造商名。
 *
 * `MANUFACTURER` 的大小写完全不统一（`Xiaomi` / `xiaomi` / `XIAOMI`），
 * 统一成「首字母大写、其余保留」：`XIAOMI` → `Xiaomi`，`samsung` → `Samsung`。
 */
internal fun cleanManufacturer(raw: String?): String? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null
    if (value.equals("unknown", ignoreCase = true)) return null
    // 全大写 / 全小写时统一成首字母大写；混合大小写（Xiaomi、OnePlus）原样保留
    val isUniformCase = value.all { !it.isLetter() || it.isUpperCase() } ||
        value.all { !it.isLetter() || it.isLowerCase() }
    if (!isUniformCase) return value
    return value.lowercase().replaceFirstChar { it.uppercaseChar() }
}

/**
 * 组装「制造商 + 型号」，并做**去重**。
 *
 * 例：`("Xiaomi", "Xiaomi 14 Pro")` → `Xiaomi 14 Pro`（不重复）；
 * `("Xiaomi", "REDMI K60 Pro")` → `REDMI K60 Pro`（子品牌已隐含厂商）；
 * `("Xiaomi", "22127RK46C")` → `Xiaomi 22127RK46C`。
 */
internal fun combineManufacturerAndModel(manufacturer: String?, model: String?): String {
    val maker = cleanManufacturer(manufacturer)?.takeUnless { it == UNKNOWN_LABEL }
    val name = cleanModel(model)?.takeUnless { it == UNKNOWN_LABEL }
    return when {
        name == null && maker == null -> UNKNOWN_LABEL
        name == null -> maker!!
        maker == null -> name
        // 型号里已经带了厂商名 / 子品牌名就不再前缀
        modelImpliesManufacturer(name, maker) -> name
        else -> "$maker $name"
    }
}

/**
 * 制造商 → 其名下会在型号里出现的品牌词。
 *
 * 小米的 `MANUFACTURER` 恒为 `Xiaomi`，但型号写的是 `REDMI K60 Pro`；
 * 三星的型号是 `SM-G991B`（不含品牌词，需要前缀），Pixel 的型号是 `Pixel 7 Pro`。
 * 不做这张表就只能得到「Xiaomi REDMI K60 Pro」这种别扭文案。
 */
private val MANUFACTURER_ALIASES: Map<String, Set<String>> = mapOf(
    "xiaomi" to setOf("xiaomi", "redmi", "poco", "mi"),
    "samsung" to setOf("samsung", "galaxy"),
    "google" to setOf("google", "pixel"),
    "oppo" to setOf("oppo", "oneplus", "realme", "oplus"),
    "vivo" to setOf("vivo", "iqoo"),
    "huawei" to setOf("huawei", "honor"),
    "honor" to setOf("honor"),
    "meizu" to setOf("meizu", "mblu"),
    "motorola" to setOf("motorola", "moto"),
)

/** 型号是否已隐含厂商（字面包含，或含该厂商的子品牌词） */
private fun modelImpliesManufacturer(model: String, manufacturer: String): Boolean {
    val makerKey = normalizeForCompare(manufacturer)
    if (normalizeForCompare(model).contains(makerKey)) return true
    val aliases = MANUFACTURER_ALIASES[makerKey] ?: return false
    val words = model.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    return aliases.any { it in words }
}

/**
 * 型号解析：`MODEL` 优先，内部编号让位给营销名。
 *
 * @param model `Build.MODEL`
 * @param marketName `ro.product.marketname`（部分 ROM 才有，可能是空串）
 */
internal fun resolveModel(model: String?, marketName: String?): String {
    val name = cleanModel(model)
    val market = cleanModel(marketName)
    // MODEL 缺失，或只是内部编号时，营销名更可读
    if (market != null && (name == null || looksLikeInternalModelCode(name))) return market
    return name ?: market ?: UNKNOWN_LABEL
}

/**
 * 纯函数版的身份组装（`Build` 取值的可测替身）。
 *
 * 所有参数都是 `String?`，JVM 单测可以直接构造任意厂商组合。
 */
internal fun buildIdentity(
    device: String?,
    product: String?,
    board: String?,
    model: String?,
    manufacturer: String?,
    brand: String?,
    marketName: String?,
): DeviceIdentity = DeviceIdentity(
    codeName = resolveCodeName(device, product, board),
    model = resolveModel(model, marketName),
    manufacturer = cleanManufacturer(manufacturer)
        ?: cleanManufacturer(brand)
        ?: UNKNOWN_LABEL,
)

/** 比较用归一化：只保留字母数字，全部小写 */
private fun normalizeForCompare(value: String): String =
    value.lowercase().filter { it.isLetterOrDigit() }
