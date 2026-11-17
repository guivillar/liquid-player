// Leitor de contêiner MP4 em Kotlin puro: tags iTunes, capa embutida e parâmetros de áudio
// (ALAC: bits, taxa, canais, a partir do "magic cookie"; AAC: taxa e canais). Sem Android.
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
    // Pasta opcional com músicas reais para o teste de varredura (ex.: o pendrive).
    System.getenv("MUSIC_SAMPLES")?.let { systemProperty("musicSamples", it) }
}
