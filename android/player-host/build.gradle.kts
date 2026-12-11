plugins { id("com.android.library"); kotlin("android") }

/**
 * 播放内核宿主：内核目录、下载、校验、安装、动态加载与错误归一。
 *
 * 这里**不依赖任何播放引擎**。内置引擎由 `:shared` 实现并注册进来，
 * 这样新增一个内核不需要改宿主，只需要多一个 `PlayerKernelFactory`。
 */
android {
    namespace = "com.hgtv.star.player.host"
    compileSdk = 36
    defaultConfig { minSdk = 19 }
    buildFeatures { buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions { jvmTarget = "1.8" }
    testOptions { unitTests.isReturnDefaultValues = true }
    packaging {
        resources.excludes += setOf(
            "META-INF/versions/**", "META-INF/*.kotlin_module",
            "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/*.version",
        )
    }
}

dependencies {
    api(project(":player-api"))
    // 错误归一复用 core 的 canonical code / AppFailure，不另造一套。
    implementation(project(":core"))
    // 目录与内核包下载。版本与 shared 的传输层一致，避免两个 OkHttp 版本同时进包。
    implementation("com.squareup.okhttp3:okhttp:3.12.13")
    testImplementation(libs.junit)
    // 单测跑在 JVM 上，org.json 用 maven 版本；设备运行时用 framework 实现。
    testImplementation(libs.json)
}
