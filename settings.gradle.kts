pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "LiquidGlassPlayer"

// Aplicativo Android (UI, serviço de reprodução, biblioteca, banco, agendamentos).
include(":app")
// Bibliotecas Kotlin puras, testáveis no Mac sem emulador.
include(":core-metadata")   // Leitor de MP4/M4A: tags, capas e parâmetros ALAC/AAC.
include(":core-playlist")   // Importação/exportação M3U/M3U8.
include(":core-stats")      // Regra de contagem de reproduções e cálculo de semanas/TOP 10.
// Decodificador FFmpeg (ALAC/AAC) para Media3, com biblioteca nativa ARM32.
include(":decoder-ffmpeg")
