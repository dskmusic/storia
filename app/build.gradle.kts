import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Versión: version.properties (versionName=1.0.0). Se puede forzar con -PversionName=1.0.1 (la Action lo hace).
// versionCode sale del número (1.2.8 → 10208): crece siempre que la versión crece.
val versionProps = Properties().apply {
    val f = rootProject.file("version.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val appVersionName: String = ((findProperty("versionName") as String?) ?: versionProps.getProperty("versionName") ?: "1.0.0").trim()
val appVersionCode: Int = appVersionName.split(".").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    .let { (it.getOrElse(0) { 0 } * 10000 + it.getOrElse(1) { 0 } * 100 + it.getOrElse(2) { 0 }).coerceAtLeast(1) }
// Firma de release: con KEYSTORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS y KEY_PASSWORD (las pone la Action) se firma con tu
// keystore; sin ellas (compilación local) se usa la firma de depuración.
val releaseKeystore: String? = System.getenv("KEYSTORE_FILE")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.dskmusic.storia"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.dskmusic.storia"
        minSdk = 26
        targetSdk = 36
        versionCode = appVersionCode
        versionName = appVersionName
        externalNativeBuild { cmake { arguments += "-DANDROID_STL=c++_shared" } }
        // Solo arm64-v8a: llama.cpp y sherpa-onnx van precompilados para arm64.
        ndk { abiFilters += setOf("arm64-v8a") }
    }

    androidResources {
        localeFilters += setOf("es", "en")
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        // llama.cpp carga las variantes de CPU (libggml-cpu-*.so) desde nativeLibraryDir: hay que extraerlas al instalar.
        jniLibs {
            useLegacyPackaging = true
            // las .so de llama también se enlazan por CMake (IMPORTED): que no se empaqueten dos veces
            pickFirsts += listOf("**/libllama.so", "**/libggml.so", "**/libggml-base.so", "**/libonnxruntime.so")
        }
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/INDEX.LIST", "/META-INF/DEPENDENCIES")
        }
    }
}

kotlin {
    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.foundation.layout.ExperimentalLayoutApi",
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
            "kotlinx.serialization.ExperimentalSerializationApi",
        )
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.onnxruntime.android)
    // sherpa-onnx (voz): AAR con ONNX Runtime enlazada estáticamente (no choca con onnxruntime-android).
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-2.0.3.aar"))
}
