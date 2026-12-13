import java.util.Properties

plugins { id("com.android.library"); kotlin("android") }

/**
 * 跨端共享层：账号 / 会话 / 收藏 / 进度 / 封面 / 播放传输 / 弹幕渲染 / 调试面板。
 *
 * 这里**不放任何页面**，也不认识 TV 与手机各自的版面语言。
 * 依赖方向是单向的：`core ← shared ← feature-shell ← app`。
 */
android {
    namespace = "com.hgtv.star.shared"
    compileSdk = 36
    defaultConfig { minSdk = 19 }
    defaultConfig {
        // Debug 默认插件目录地址只放在本机未跟踪配置里；缺失时 Debug 也不自动加源。
        val debugDefaults = Properties().apply {
            val file = rootProject.file("debug-defaults.properties")
            if (file.isFile) file.inputStream().use { load(it) }
        }
        val catalogUrl = debugDefaults.getProperty("content.plugin.catalog.url", "")
            .trim()
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "CONTENT_PLUGIN_CATALOG_URL", "\"$catalogUrl\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }
    kotlinOptions { jvmTarget = "1.8" }
    testOptions {
        unitTests { isIncludeAndroidResources = true; isReturnDefaultValues = true }
    }
    packaging {
        resources.excludes += setOf(
            "META-INF/versions/**", "META-INF/*.kotlin_module",
            "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/*.version",
        )
    }
}

dependencies {
    // 内容平台 SPI 与动态插件宿主；两端页面以后只认 PlatformDescriptor / ContentGateway。
    api(project(":content-api"))
    api(project(":content-host"))
    // 红果协议只以 .hgtvc 插件分发（tools/content-plugins/build.sh 打包），
    // 宿主 APK 不再编译任何红果实现；宿主只依赖 SPI + 宿主 core。
    // 播放内核 SPI 与宿主：两端页面只认 PlayerKernel / KernelError。
    // Exo / 系统内核各自是独立模块（插件目录结构），编译期直接引用；
    // IJK / MPV / Media3 的宿主代码与源码保留，但当前阶段由
    // PlayerKernels.DYNAMIC_KERNELS_ENABLED 统一关闭，只注册内置 Exo。
    api(project(":player-host"))
    api(project(":player-api"))
    implementation(project(":player-exo"))
    implementation(project(":player-system"))
    // core 是纯 JVM（网络协议 / 签名 / 解析 / 状态机），shared 把它原样转出去，
    // 两端页面都直接用到里面的类型。
    api(project(":core"))
    api(libs.androidx.core)
    // 兼容层的 VectorDrawableCompat（API 21 以下要它才能解矢量图）。
    api(libs.androidx.vectordrawable)
    implementation(libs.okhttp)
    implementation(libs.coroutines.android)
    // 扫码登录的二维码生成。
    implementation(libs.zxing.core)
    // MediaSession（TV 端的媒体键 / 手机的锁屏控制）都走这一层。
    api(libs.androidx.media)

    // 公共层自己的单测。这里只放**不碰 Android 框架**的纯逻辑（颜色 / 文本压缩 /
    // 触摸判定这类），因此跑在普通 JVM 上即可，不需要 Robolectric。
    // 碰框架的那部分由两端的真机回归覆盖（见 docs/多端重构-差异矩阵与迁移.md 的验证清单）。
    testImplementation(libs.junit)
    // layout.json 解析单测：JVM 上用真实 org.json（android.jar 只有 stub）。
    testImplementation(libs.json)
    // P2-04 假内核契约测试：SessionPlaybackPlayer 依赖 Android Context 与 Handler，
    // Robolectric 在 JVM 上提供这两者，不需要真机。
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
}
