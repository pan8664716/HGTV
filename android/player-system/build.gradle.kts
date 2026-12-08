plugins { id("com.android.library"); kotlin("android") }

/**
 * 系统播放器内置内核。
 *
 * 与 `:player-exo` 保持同一种插件目录结构：独立模块 + 工厂 + `PlayerKernel` 实现，
 * 但直接编译进 APK。系统内核不需要任何播放引擎依赖，只使用 `android.media.MediaPlayer`。
 */
android {
    namespace = "com.hgtv.kernel.system"
    compileSdk = 36
    defaultConfig { minSdk = 19 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions { jvmTarget = "1.8" }
    packaging {
        resources.excludes += setOf(
            "META-INF/versions/**", "META-INF/*.kotlin_module",
            "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/*.version",
        )
    }
}

dependencies {
    api(project(":player-api"))
}
