# Omni R8 规则
#
# ## 为什么这些规则是必需的
#
# 各平台解析器通过反射读取 JSON 字段，OkHttp / kotlinx.serialization /
# Miuix 也都有反射入口。R8 默认会重命名或移除这些成员，
# release 包会在运行时抛 `NoSuchMethodError` / `SerializationException`，
# 而 debug 包完全正常 —— 这类问题只有 release 构建才暴露。

# ---------------------------------------------------------------------------
# 通用
# ---------------------------------------------------------------------------

# 保留行号，崩溃栈才有意义
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 保留注解与泛型签名（Hilt / Room / 序列化都依赖）
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# ---------------------------------------------------------------------------
# kotlinx.serialization
# ---------------------------------------------------------------------------

# 序列化器由编译器插件生成，R8 不能裁掉
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.ashcrest.omni.**$$serializer { *; }
-keepclassmembers class com.ashcrest.omni.** {
    *** Companion;
}
-keepclasseswithmembers class com.ashcrest.omni.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# 路由的 @Serializable 多态序列化：进程死亡恢复依赖它
-keep @kotlinx.serialization.Serializable class com.ashcrest.omni.app.** { *; }

# ---------------------------------------------------------------------------
# Hilt / Dagger
# ---------------------------------------------------------------------------

-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper

# Hilt 生成的组件
-keep,allowobfuscation @interface dagger.hilt.android.lifecycle.HiltViewModel
-keepclassmembers @dagger.hilt.android.lifecycle.HiltViewModel class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}

# ---------------------------------------------------------------------------
# Room
# ---------------------------------------------------------------------------

-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# ---------------------------------------------------------------------------
# OkHttp / Okio
# ---------------------------------------------------------------------------

-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# OkHttp 的平台探测会反射这些类
-keepnames class okhttp3.internal.platform.Platform
-keep class okhttp3.internal.platform.** { *; }

# ---------------------------------------------------------------------------
# Coil
# ---------------------------------------------------------------------------

-dontwarn coil3.**

# ---------------------------------------------------------------------------
# Timber
# ---------------------------------------------------------------------------

# Timber 的 DebugTree 只在 debug 用，release 里裁掉
-assumenosideeffects class timber.log.Timber {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}

# ---------------------------------------------------------------------------
# FFmpegKit
#
# 核心逻辑全在 JNI 层（libffmpegkit.so），Java 侧只是薄封装。
# R8 不知道哪些方法会被 native 代码回调，必须显式保留，
# 否则 release 包会在 execute() 时抛 UnsatisfiedLinkError 或静默不回调。
# ---------------------------------------------------------------------------

-keep class com.arthenica.ffmpegkit.** { *; }
-keep interface com.arthenica.ffmpegkit.** { *; }

# native 方法与其所在类强绑定
-keepclasseswithmembernames class * {
    native <methods>;
}

# 回调接口由 native 层调用（FFmpegSessionCompleteCallback 等）
-keep class * implements com.arthenica.ffmpegkit.FFmpegSessionCompleteCallback { *; }
-keep class * implements com.arthenica.ffmpegkit.LogCallback { *; }
-keep class * implements com.arthenica.ffmpegkit.StatisticsCallback { *; }

# FFmpegKit 内部用 org.json 解析 ffprobe 输出
-keep class org.json.** { *; }
-dontwarn org.json.**

# ---------------------------------------------------------------------------
# 解析器模块
#
# 各解析器通过 `@Inject` 构造，且 JSON 取值靠字符串 key（不涉及反射），
# 所以不需要保留全部成员。但 `IParser` 的实现类必须保留类名，
# 因为 `ParserRegistry` 的列表顺序是语义的一部分。
# ---------------------------------------------------------------------------

-keep class * implements com.ashcrest.omni.parser.core.IParser { *; }
# 只保留对外契约的类名（ParserRegistry 的列表顺序是语义的一部分），
# 其余 parser-core 内部类允许 R8 正常裁剪与混淆。
-keepnames class com.ashcrest.omni.parser.core.IParser
-keepnames class com.ashcrest.omni.parser.core.ParseResult
-keepnames class com.ashcrest.omni.parser.core.MediaInfo
-keepnames class com.ashcrest.omni.parser.core.TrackVariant

# ---------------------------------------------------------------------------
# 系统适配（反射读取 SystemProperties）
# ---------------------------------------------------------------------------

# Vendor 识别用反射读 android.os.SystemProperties，失败必须静默降级
-keep class android.os.SystemProperties { *; }
-dontwarn android.os.SystemProperties

# ---------------------------------------------------------------------------
# HiddenApiBypass（预测性返回开关）
#
# 只用它解除 ApplicationInfo.setEnableOnBackInvokedCallback 的隐藏 API 拦截。
# AAR 自带 consumer proguard 规则（-keepclassmembers Helper$* { *; }），
# 这里再显式保留一份：release 会 minify，若 Helper 的内部成员被改名/裁掉，
# 它靠 Unsafe 反射写入方法签名的逻辑会静默失效 —— 表现就是开关再次变成摆设。
# ---------------------------------------------------------------------------

-keep class org.lsposed.hiddenapibypass.** { *; }
-keepclassmembers class org.lsposed.hiddenapibypass.Helper$* { *; }
-dontwarn org.lsposed.hiddenapibypass.**
-dontwarn dalvik.system.VMRuntime

# setEnableOnBackInvokedCallback 是 @hide 方法，编译期不可见，
# 用字符串反射调用，R8 无从判断，必须关掉这一类的告警
-dontwarn android.content.pm.ApplicationInfo

# ---------------------------------------------------------------------------
# 枚举
# ---------------------------------------------------------------------------

# 枚举的 values() / valueOf() 被广泛使用（平台 key、格式 key）
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ---------------------------------------------------------------------------
# Parcelable / Serializable
# ---------------------------------------------------------------------------

-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# ---------------------------------------------------------------------------
# 协程
# ---------------------------------------------------------------------------

-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-dontwarn kotlinx.coroutines.**
