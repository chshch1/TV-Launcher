import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.csc.mitv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.csc.mitv"
        // Android 6.0: the five sets this builds for all run it, so 5.x is gone with them.
        minSdk = 23
        targetSdk = 34
        versionCode = 4
        versionName = "0.1.3"
        // 32-bit ARM only: these sets are all armeabi-v7a, and the path library was the only .so.
        // The x86 and arm64 copies were 17 KB of nothing in the APK.
        ndk { abiFilters += listOf("armeabi-v7a") }
        // `./gradlew -Pdiag ...`: a build for one reporter's TV whose logcat shows no app lines;
        // see system/DiagLog.kt.
        val diag = project.hasProperty("diag")
        buildConfigField("boolean", "DIAG", diag.toString())
        if (diag) versionNameSuffix = "-diag"
    }

    // A call newer than minSdk fails the release build (lintVital runs with assembleRelease):
    // 1.74 shipped Context.getSystemService(Class), Android 6+, in the guard's onServiceConnected,
    // and the guard crashed on every bind on Android 5 (issues #1010 #1012 #1017 #1018).
    lint {
        fatal += "NewApi"
    }

    // The TVs only accept updates signed with the key Aerial was first installed with. That key
    // lives outside version control in local/; without it the build falls
    // back to this machine's debug key, which installs fresh but cannot update existing copies.
    val signingProps = rootProject.file("local/signing.properties")
    signingConfigs {
        if (signingProps.exists()) {
            val p = Properties().apply { signingProps.inputStream().use { load(it) } }
            create("aerial") {
                storeFile = rootProject.file("local/" + p.getProperty("storeFile"))
                storePassword = p.getProperty("storePassword")
                keyAlias = p.getProperty("keyAlias")
                keyPassword = p.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("aerial") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        // No core library desugaring: its desugared copy of java.time was 12,490 classes, a third
        // of the dex. The clock and the lunar table read Calendar and day arithmetic instead.
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin-tooling-metadata.json")
        // AGP merges the baseline profiles shipped inside dependencies into assets/dexopt. Android 6
        // never reads them (it predates profileinstaller) and the dependency was dropped, so the
        // 4.9 KB only takes up room.
    }
    androidResources {
        ignoreAssetsPatterns += "!dexopt"
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    // Compose 1.9.5, the last release that runs on Android 5.0 (1.10 raised minSdk to 23).
    val composeBom = platform("androidx.compose:compose-bom:2025.11.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2")
    implementation("androidx.core:core-ktx:1.16.0")
    // Aerial films. 1.8 is the last Media3 that runs on Android 5.0 (1.9 raised minSdk to 23).
    implementation("androidx.media3:media3-exoplayer:1.8.1")
    implementation("androidx.media3:media3-datasource:1.8.1")
    implementation("androidx.media3:media3-database:1.8.1")
    // Phone setup page (a tiny LAN web server) and the QR code that opens it.
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.3")
}

// The APK is named MiTV.apk: one build, one APK.
androidComponents {
    onVariants { variant ->
        variant.outputs.forEach { output ->
            (output as com.android.build.api.variant.impl.VariantOutputImpl).outputFileName.set("MiTV.apk")
        }
    }
}
