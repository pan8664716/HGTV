plugins { kotlin("jvm"); application }

/**
 * 红果内容源插件。
 *
 * 它实现与动态插件相同的 `ContentPlugin` / `ContentProvider` 契约，但只构建成
 * `.hgtvc` 插件包，不随 APK 打包；用户在「设置 → 内容平台」从插件目录下载安装。
 */
kotlin {
    jvmToolchain(17)
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
    }
}
java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

dependencies {
    api(project(":content-api"))
    // 红果协议实现（ContentRepository / 账号 / 加密 / 网络）就在本模块；core 只提供 UI 模型。
    api(project(":core"))
    // 红果登录协议（QrLogin / PhoneLogin）的构造函数直接引用 OkHttp 类型。
    implementation(libs.okhttp)
    implementation(libs.json)
    implementation(libs.coroutines.core)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp)
}

application { mainClass.set("com.hgtv.star.core.ProbeKt") }
