plugins { id("com.android.library"); kotlin("android") }

/**
 * 三态壳层：P6.2 合并原 `feature-tv` / `feature-phone` 的落点。
 *
 * P6.2b2 起，TV / 手机页面整体迁入本模块。
 * 包名保持 `com.hgtv.star.tv` / `com.hgtv.star.phone` 不变，
 * `app` 只依赖本模块的工厂与页面实现。
 */
android {
    namespace = "com.hgtv.star.shell"
    compileSdk = 36
    defaultConfig { minSdk = 19 }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }
    kotlinOptions { jvmTarget = "1.8" }
    packaging {
        resources.excludes += setOf(
            "META-INF/versions/**", "META-INF/*.kotlin_module",
            "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/*.version",
        )
    }
}

dependencies {
    api(project(":shared"))
    // P2-01：shared 的 OkHttp / ZXing / Coroutines 降为 implementation 后，
    // 这里需要显式声明自己直接 import 的库。
    implementation("com.squareup.okhttp3:okhttp:3.12.13")
    implementation("com.google.zxing:core:3.4.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // TV 网格 / 首页剧架；手机推荐流与剧场网格。
    implementation("androidx.recyclerview:recyclerview:1.3.1")
    implementation("androidx.viewpager2:viewpager2:1.1.0")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
}
