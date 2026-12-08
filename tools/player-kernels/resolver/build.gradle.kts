plugins { java }

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

val engine: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
}

dependencies {
    engine("io.github.blankyn:ijkplayer-java:0.0.16")
    engine("io.github.blankyn:ijkplayer-ex_so:0.0.16")
    engine("com.google.android.exoplayer:exoplayer-core:2.19.1")
    engine("com.google.android.exoplayer:exoplayer-hls:2.19.1")
    engine("com.google.android.exoplayer:exoplayer-dash:2.19.1")
    engine("androidx.media3:media3-exoplayer:1.4.1")
    engine("androidx.media3:media3-exoplayer-hls:1.4.1")
    engine("dev.jdtech.mpv:libmpv:0.4.1")
}

tasks.register("printEngine") {
    doLast {
        engine.files.sortedBy { it.name }.forEach { println(it.absolutePath) }
    }
}
