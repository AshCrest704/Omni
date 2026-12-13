package com.ashcrest.omni.core.system.picker

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContract

/**
 * 一个图库选择器「提供方」。
 *
 * 国内 ROM 的图库选择器各不相同：
 * - 小米：`com.miui.gallery` → `com.miui.gallery.picker.PickGalleryActivity`
 * - OPPO / 一加：`com.coloros.gallery3d` → `.picker.PickGalleryActivity`
 * - vivo：`com.vivo.gallery` → `.ui.picker.PickGalleryActivity`
 * - 荣耀：`com.hihonor.photos` → `.picker.PickGalleryActivity`
 * - 华为：`com.huawei.photos` → `.picker.PickGalleryActivity`
 *
 * 它们**都不是** Android 官方的 Photo Picker（`MediaStore.ACTION_PICK_IMAGES`），
 * 而是各自实现的 `ACTION_PICK` / 私有 action。官方 Photo Picker 在这些机型上
 * 会调到 `com.android.photopicker.hyper.HyperMainActivity`（小米的 Photo Picker 壳），
 * 它**不显示厂商自建相册**（如「相机」「截图」「自定义相册」），
 * 只有原生图库选择器才有这些分类。
 *
 * @param packageName 图库应用包名，用于 `Intent.setPackage` 精确投递
 * @param activityName 目标 Activity 全限定名
 * @param action 该选择器接受的 action
 */
internal data class GalleryPickerProvider(
    val packageName: String,
    val activityName: String,
    val action: String,
)

/**
 * 国内主流 ROM 的图库选择器清单，**按优先级排列**。
 *
 * 顺序即尝试顺序：先试排在前面的，`ActivityNotFoundException` 就换下一个，
 * 全部失败再退回官方 Photo Picker。
 */
internal val GalleryPickerProviders: List<GalleryPickerProvider> = listOf(
    // 小米 / Redmi / POCO
    GalleryPickerProvider(
        packageName = "com.miui.gallery",
        activityName = "com.miui.gallery.picker.PickGalleryActivity",
        action = Intent.ACTION_PICK,
    ),
    // OPPO / 一加 / realme
    GalleryPickerProvider(
        packageName = "com.coloros.gallery3d",
        activityName = "com.coloros.gallery3d.picker.PickGalleryActivity",
        action = Intent.ACTION_PICK,
    ),
    // vivo / iQOO
    GalleryPickerProvider(
        packageName = "com.vivo.gallery",
        activityName = "com.vivo.gallery.ui.picker.PickGalleryActivity",
        action = Intent.ACTION_PICK,
    ),
    // 荣耀
    GalleryPickerProvider(
        packageName = "com.hihonor.photos",
        activityName = "com.hihonor.photos.picker.PickGalleryActivity",
        action = Intent.ACTION_PICK,
    ),
    // 华为（含旧荣耀）
    GalleryPickerProvider(
        packageName = "com.huawei.photos",
        activityName = "com.huawei.photos.picker.PickGalleryActivity",
        action = Intent.ACTION_PICK,
    ),
)

/**
 * 优先调用**厂商原生图库选择器**的图片/视频选择契约。
 *
 * ## 为什么不用 `ActivityResultContracts.PickVisualMedia`
 *
 * `PickVisualMedia` 走的是 `MediaStore.ACTION_PICK_IMAGES`（Android 13+ 官方 Photo Picker）。
 * 国内 ROM 虽然也实现了它，但小米等厂商把它接到了
 * `com.android.photopicker.hyper.HyperMainActivity` —— 那是**系统 Photo Picker 的壳**，
 * 里面只有「照片 / 相册」两个扁平分类，**不显示厂商图库的自建相册**
 * （相机胶卷、截图、微信保存、用户自建相册等）。
 *
 * 用户要的是原生图库那种带完整相册分类的选择器，所以这里改为：
 * 1. 先按 [GalleryPickerProviders] 逐个尝试厂商图库 Activity；
 * 2. 全部不可用（非该 ROM / 图库被卸载 / 被冻结）时，退回官方 `PickVisualMedia`。
 *
 * ## 为什么用 `ACTION_PICK` 而不是 `ACTION_PICK_IMAGES`
 *
 * 厂商图库 Activity 暴露的是传统 `ACTION_PICK` + `MediaStore` 内容 URI 协议，
 * 这是从 Android 2.x 就存在的稳定接口；`ACTION_PICK_IMAGES` 是新 API，
 * 厂商接到自己的 Photo Picker 壳上，反而绕开了原生图库。
 *
 * ## 权限语义
 *
 * `ACTION_PICK` 返回的是**单个选中项的 URI**，且系统会自动给调用方授予
 * 该 URI 的读权限 —— 与 Photo Picker 一样是「按项授权」，不是整个相册目录。
 *
 * @param mimeType 要筛选的 MIME 类型，如 `image` 或 `video` 的通配（写成带斜杠的形式
 *   会在这个文档注释里引入嵌套块注释起始符，Kotlin 编译器会报 Unclosed comment）
 */
class VendorGalleryPickContract(
    private val mimeType: String,
) : ActivityResultContract<Unit, Uri?>() {


    override fun createIntent(context: Context, input: Unit): Intent {
        // 逐个探测哪个厂商图库存在。
        //
        // ## 为什么用 `getActivityInfo` 而不是 `resolveActivity`（踩过的坑）
        //
        // `resolveActivity` 要求目标 Activity 的 **intent-filter 匹配**这个 Intent。
        // 厂商图库的 `PickGalleryActivity` 多数**没有**为 `ACTION_PICK` 注册 filter
        // （它们靠系统内部 explicit intent 调用），所以即使包可见，
        // `resolveActivity(intent with ACTION_PICK)` 也会返回 null。
        //
        // `getActivityInfo(ComponentName, 0)` 直接按组件名查询 —— 只要包可见且
        // Activity 存在就返回，不要求 filter 匹配。这才是探测「某 Activity 是否存在」
        // 的正确方式。
        //
        // 前提：manifest 的 `<queries>` 必须声明这些包（Android 11+ 包可见性），
        // 否则查询会抛 `NameNotFoundException`。
        GalleryPickerProviders.forEach { provider ->
            val component = ComponentName(provider.packageName, provider.activityName)
            val exists = runCatching {
                context.packageManager.getActivityInfo(component, 0)
            }.isSuccess
            if (exists) {
                return Intent(provider.action).apply {
                    this.component = component
                    type = mimeType
                    // 部分厂商图库要求显式带上 MIME 数组才会显示相册分类
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(mimeType))
                    // 单选：让图库只允许选一个（转换一次只能处理一个文件）
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
        }

        // 全都不存在 → 退回官方 Photo Picker（行为与 PickVisualMedia 一致）
        return Intent(MediaStore.ACTION_PICK_IMAGES).apply {
            type = mimeType
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
        if (resultCode != Activity.RESULT_OK) return null
        // `ACTION_PICK` 与 `ACTION_PICK_IMAGES` 都返回 data.data（单选用）
        return intent?.data
    }
}
