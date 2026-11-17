// Decodificador FFmpeg para Media3 (código do androidx/media 1.11.1, licença Apache 2.0),
// compilado aqui apenas com os decodificadores ALAC e AAC. A biblioteca nativa é gerada por
// tools/compilar-ffmpeg.sh; sem ela o módulo compila, mas FfmpegLibrary.isAvailable() = false.
plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "androidx.media3.decoder.ffmpeg"
    compileSdk = 36
    ndkVersion = "27.3.13750724"

    defaultConfig {
        minSdk = 24
        consumerProguardFiles("proguard-rules.txt")
        ndk {
            // armeabi-v7a: central multimídia (ARM32). x86_64: apenas para testes no emulador do Mac.
            abiFilters += listOf("armeabi-v7a", "x86_64")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    if (file("src/main/jni/ffmpeg/android-libs").exists()) {
        externalNativeBuild {
            cmake {
                path = file("src/main/jni/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }
}

dependencies {
    api(libs.media3.decoder)
    implementation(libs.media3.exoplayer)
    implementation(libs.androidx.annotation)
    compileOnly("org.checkerframework:checker-qual:3.48.4")
}
