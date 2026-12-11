plugins { `java-library` }

/**
 * 播放内核纯决策的 JVM 单测。
 *
 * player-ijk / player-mpv / player-media3 不注册进主构建（由
 * tools/player-kernels/build.sh 用 javac 单独编译打包 .hgtvk），内核里的
 * 无 Android 依赖判定逻辑通过 srcDir 直引同一份源文件，在这里用 JUnit 钉死。
 * 源文件保持唯一：内核打包与本测试编译读的是同一个文件。
 */
sourceSets {
    main {
        java {
            srcDir("../player-mpv/src/main/java/com/hgtv/kernel/mpv")
            include("**/MpvEventPolicy.java")
        }
    }
}

dependencies {
    testImplementation(libs.junit)
}
