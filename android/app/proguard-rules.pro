-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn javax.mail.**
-dontwarn javax.activation.**

# 正式包里去掉**诊断日志**（v / d / i 三档），保留 w / e 两档。
#
# 为什么要显式配这一条：`Log.i` 是同步写，而且字符串拼接在**调用之前**就已经算好了——
# 一屏几十行、一次滚动几百行，这笔开销会实打实地压在 UI 线程上。
# `ArtworkTiming` 与 `SeriesGrid` 里那些诊断日志自己用 `BuildConfig.DEBUG` 门控过
# （R8 能把那几处整段删掉），但散在各处的 `Log.i("HGTV", ...)`（首页就绪耗时、
# 播放首帧、弹幕条数、账号同步跳过…）没有门控，正式包里一直留着。
# 这里按「调用无副作用」声明，R8 会把它们连同字符串拼接一起删掉。
#
# 只删 v/d/i：`Log.w` / `Log.e` 打的是真的出问题的地方（本机记录落盘失败、
# 弹幕拉取失败…），这些在用户反馈里是唯一的线索，不能删。
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
    public static *** i(...);
}

# 诊断要读**异常类名**：`Diagnostics.chainOf` 与调试面板的「错误」行都是
# 「类名: message <- 类的 cause」，release 里这些类名会被混淆成 `y1` / `a1` 这种短码，
# 现场就是「播放失败 · Y1」「y1: 播放地址已失效」——用户报上来对不上任何代码路径（1.2.7 实测）。
# 只保留名字（-keepnames），不阻止裁剪与优化，也不碰成员：Throwable 子类本来就只有几十个，
# 体积影响可以忽略。
-keepnames class * extends java.lang.Throwable

# ExoPlayer 2.19.1 的 PlayerView 构造函数同时包含 TextureView / SurfaceView 分支。
# R8 内联后会触发 Android 12 的 ART 校验错误（VerifyError），因此禁止优化该类。
-keep class com.google.android.exoplayer2.ui.PlayerView { *; }

# ========== 会话保活 ==========
# 心跳与装配入口都是 R8 看不到外部调用者的入口（`Application` 反射式调用链之外、
# 广播 action 是字符串），改名不会有功能问题，但线上排查时要能对上日志里的类名；
# 这两条同时也挡住「按字符串匹配 action / 键名」的那类裁剪。
-keep class com.hgtv.star.shared.data.SessionBootstrap { public *; }
-keep class com.hgtv.star.shared.data.SessionEvents { *; }
-dontwarn okhttp3.**
-dontwarn okio.**

# ========== 内容平台插件 ==========
# 插件 ABI 是跨进程边界：接口、DTO、注册表和宿主入口都不能被 R8 改名，
# 否则独立编译的插件按原类名找不到宿主类型。插件实现类由反射实例化，保留无参构造。
-keep interface com.hgtv.star.content.api.** { *; }
-keep class com.hgtv.star.content.api.** { *; }
-keep class com.hgtv.star.content.host.** { *; }
-keep class * implements com.hgtv.star.content.api.ContentPlugin {
    public <init>();
}
# 官方 trusted 插件（红果）按原类名 / 原方法名调用宿主 core 协议；插件 dex 独立编译，
# R8 看不到这些引用，必须整包保留，否则正式包会 NoSuchMethodError / ClassNotFound。
-keep class com.hgtv.star.core.** { *; }
# 插件 dex 也按原始 API 调用 OkHttp；Release 混淆 OkHttpClient$Builder 后会出现
# NoClassDefFoundError。这里保留 ABI，避免动态插件在正式包里找不到宿主实现。
-keep class okhttp3.** { *; }
-keep class okio.** { *; }
# 红果适配器是 Kotlin 编译的独立 dex，会按原名引用 Function0 / Intrinsics / Lazy 等；
# Kotlin 运行时被改名同样会让动态插件在正式包里加载失败。
-keep class kotlin.** { *; }

# ========== Medusa 签名 ==========
# `defaultAutonomousState()` 用 `java.lang.management.ManagementFactory` 取进程号，
# 这个包在 Android 运行时**不存在**（只有桌面 JVM 有）。调用点已经包在 `runCatching`
# 里，取不到就回落成 1，所以这里只需放行 R8 的「缺失类」检查；不加这一条，
# `:app:minifyReleaseWithR8` 会直接以 `Missing classes detected` 中断打包。
-dontwarn java.lang.management.**

# ========== 友盟（统计 + APM） ==========
-keep class com.umeng.** { *; }
-keep class com.uyumao.** { *; }
-keep class org.repackage.** { *; }
-keep class com.uc.** { *; }
-keep class com.efs.** { *; }
-keepclassmembers class * {
    public <init>(org.json.JSONObject);
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
