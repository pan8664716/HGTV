plugins { kotlin("jvm") }

/**
 * 红果请求签名实现（V5 / Medusa / Argus / Ladon / Passport）。
 *
 * 这个模块**不进入宿主运行时**：`:content-plugin-hongguo` 只通过
 * `HongguoSigning` 接口调用，插件构建脚本把本模块的 classes 打进 `.hgtvc`。
 * 因此签名算法只存在于红果插件的 dex 中，不会随 APK 一起分发。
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
    // VendorConstants / Bytes（SM3、hex、base64）等纯 JVM 工具仍在 core。
    implementation(project(":core"))
    testImplementation("junit:junit:4.13.2")
}
