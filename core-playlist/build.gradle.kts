// Importação e exportação de playlists M3U/M3U8 em Kotlin puro. Sem Android.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) }
}

dependencies {
    testImplementation(libs.junit)
}

tasks.test {
    // Opcional: PLAYLISTS_DIR=/Volumes/MUSICAS confere as playlists reais do pendrive.
    System.getenv("PLAYLISTS_DIR")?.let { systemProperty("playlistsDir", it) }
    testLogging { showStandardStreams = true }
}
