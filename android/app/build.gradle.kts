plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Signing is optional. Without EWJ-style keystore variables the release APK is signed with the debug key, so it installs.
val keystorePath: String? = System.getenv("SA2_KEYSTORE")

// SDL3's Java side (org.libsdl.app.SDLActivity) comes from the ReXGlue SDK build: the folder that contains
// org/libsdl/app. The workflow passes it with -Psdl.java.dir=...
val sdlJavaDir: String = providers.gradleProperty("sdl.java.dir").orNull
    ?: throw GradleException("Falta -Psdl.java.dir=<carpeta que contiene org/libsdl/app>")

android {
    namespace = "com.sa2.xbla"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sa2.xbla"
        minSdk = 29
        targetSdk = 35
        versionCode = (System.getenv("SA2_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("SA2_VERSION_NAME") ?: "1.0.0"
        // Mali Valhall (G52 and newer) and Immortalis devices. Mali Midgard (T-series) has no Vulkan.
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        create("release") {
            if (keystorePath != null) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("SA2_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SA2_KEY_ALIAS")
                keyPassword = System.getenv("SA2_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (keystorePath != null) signingConfigs.getByName("release")
                            else signingConfigs.getByName("debug")
        }
    }

    // The native libraries are extracted as real files: the GPU plugin is loaded by path, and inside the APK it is
    // "base.apk!/lib/..." (the same problem Earthworm Jim HD hit with ReXGlue v0.10).
    packaging { jniLibs { useLegacyPackaging = true } }
    sourceSets["main"].jniLibs.srcDirs("src/main/jniLibs")
    sourceSets["main"].java.srcDir(sdlJavaDir)

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // The activity result API for the file pickers (ComponentActivity), and the SAF folder reader (DocumentFile).
    implementation("androidx.activity:activity:1.9.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
}
