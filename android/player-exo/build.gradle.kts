plugins { id("com.android.library") }

/**
 * ExoPlayer 内置内核。
 *
 * 目录结构保持与动态内核一致（一个独立模块、一个工厂、一个 PlayerKernel 实现），
 * 但不再打成 `.hgtvk` 资产，也不走 DexClassLoader：编译期直接进 APK。
 * 这样 R8 可以裁剪未用到的 Exo 类，APK 里也不必再带一份 3.6MB 的 dex 资产。
 *
 * 只有本模块允许出现 `com.google.android.exoplayer2`；页面、shared、player-system
 * 仍然只认 `:player-api`。
 */
android {
    namespace = "com.hgtv.kernel.exo"
    compileSdk = 36
    defaultConfig { minSdk = 19 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    packaging {
        resources.excludes += setOf(
            "META-INF/versions/**", "META-INF/*.kotlin_module",
            "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/*.version",
        )
    }
}

dependencies {
    api(project(":player-api"))
    implementation("com.google.android.exoplayer:exoplayer-core:2.19.1")
    implementation("com.google.android.exoplayer:exoplayer-hls:2.19.1")
}
