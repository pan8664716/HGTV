plugins { id("com.android.library") }

/**
 * 播放内核插件 API（纯 Java，无第三方依赖）。
 *
 * 这个模块是**宿主与内核之间唯一的 ABI**：
 * * 内置内核（ExoPlayer / 系统）直接实现这些接口；
 * * 动态下载的内核把同一份接口编译进自己的 dex，运行时由宿主 classloader 提供，
 *   因此插件不要打包本模块，也不要打包 `kotlin-stdlib`（宿主已提供）。
 *
 * 只允许出现 Android 框架类型与 `java.*` 类型，禁止 ExoPlayer / Media3 / Kotlin 类型，
 * 否则动态内核的 classloader 边界会漏。
 */
android {
    namespace = "com.hgtv.star.player.api"
    compileSdk = 36
    defaultConfig { minSdk = 19 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}
