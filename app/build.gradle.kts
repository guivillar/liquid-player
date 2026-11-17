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
        versionCode = 1
        versionName = "0.1.0-etapa2"
        vectorDrawables.useSupportLibrary = true
        ndk {
            abiFilters += listOf("armeabi-v7a", "x86_64")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Assinatura definida em Etapa 8 (chave local, fora do git).
            signingConfig = signingConfigs.getByName("debug")
            ndk { abiFilters.clear(); abiFilters += "armeabi-v7a" }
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
