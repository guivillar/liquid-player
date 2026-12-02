import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
}

// Chave de assinatura: lida de keystore.properties (fora do Git). Veja o comentário em signingConfigs.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { stream -> load(stream) }
}
val centralKey: File? = keystoreProps.getProperty("storeFile")
    ?.let { path -> rootProject.file(path) }
    ?.takeIf { file -> file.exists() }
if (centralKey == null) logger.warn("keystore.properties ausente: APK de release sairá sem assinatura")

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

    // Chave que assinou as versões instaladas na central (0.3.0 em diante). Ela e as senhas NÃO
    // ficam no repositório: são lidas de keystore.properties (ignorado pelo Git), na raiz:
    //   storeFile=keystore/liquidplayer.keystore
    //   storePassword=...
    //   keyAlias=...
    //   keyPassword=...
    // Sem esse arquivo o projeto compila mesmo assim: debug com a chave de debug padrão do Android
    // e release sem assinatura (não instala por cima das versões da central).
    signingConfigs {
        if (centralKey != null) create("central") {
            storeFile = centralKey
            storePassword = keystoreProps.getProperty("storePassword")
            keyAlias = keystoreProps.getProperty("keyAlias")
            keyPassword = keystoreProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            if (centralKey != null) signingConfig = signingConfigs.getByName("central")
            // x86_64 só para o emulador do Mac.
            ndk { abiFilters += listOf("armeabi-v7a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (centralKey != null) signingConfig = signingConfigs.getByName("central")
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
