plugins { id("com.android.library"); kotlin("android") }

/**
 * 内容插件宿主：安装包校验、版本目录、DexClassLoader 与兼容性判定。
 *
 * 只依赖 `:content-api`；不依赖 `:core` / `:shared`，避免插件宿主反向绑死红果实现。
 */
android {
    namespace = "com.hgtv.star.content.host"
    compileSdk = 36
    defaultConfig {
        minSdk = 19
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures { buildConfig = false }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions { jvmTarget = "1.8" }
    testOptions { unitTests { isReturnDefaultValues = true } }
    packaging {
        resources.excludes += setOf(
            "META-INF/versions/**", "META-INF/*.kotlin_module",
            "META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/*.version",
        )
    }
}

dependencies {
    api(project(":content-api"))
    // layout.json 校验与单测：org.json 在 JVM 单测里用真实实现（android.jar 只有 stub）。
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
