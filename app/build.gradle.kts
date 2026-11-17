plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.liquidplayer"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.liquidplayer"
        minSdk = 24
        // Android 11 da central. Mantido em 30 para que o comportamento testado seja o do aparelho.
        targetSdk = 30
        versionCode = 5
        versionName = "0.4.1"
        vectorDrawables.useSupportLibrary = true
    }

    // Chave que assinou as versões instaladas na central (0.3.0 em diante). Fica no repositório
    // (privado) para que qualquer computador gere APKs que atualizam o app sem desinstalar.
    // É uma chave de teste com as senhas padrão do Android, não uma chave de loja.
    signingConfigs {
        create("central") {
            storeFile = rootProject.file("keystore/liquidplayer.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("central")
            // x86_64 só para o emulador do Mac.
            ndk { abiFilters += listOf("armeabi-v7a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("central")
            // Central: somente ARM32. `-PemuladorX86` inclui x86_64 para testar o APK otimizado no emulador.
            ndk {
                abiFilters += "armeabi-v7a"
                if (project.hasProperty("emuladorX86")) abiFilters += "x86_64"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    lint {
        // targetSdk 30 é intencional (aparelho Android 11, instalação fora da Play Store).
        disable += listOf("ExpiredTargetSdkVersion", "OldTargetApi")
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core-metadata"))
    implementation(project(":core-playlist"))
    implementation(project(":core-stats"))
    implementation(project(":decoder-ffmpeg"))

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.recyclerview)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.work.runtime)

    testImplementation(libs.junit)
}
