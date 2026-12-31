plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.parcelhatch"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "app.parcelhatch"
        minSdk = 31
        targetSdk = 37
        versionCode = 4
        versionName = "0.3.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        create("release") {
            // Permanent release key (spec §13): keystore + passwords arrive
            // from CI secrets; the keystore itself is never committed.
            val keystorePath = System.getenv("KEYSTORE_PATH")
            if (!keystorePath.isNullOrBlank()) {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // R8 in debug as well (BayLog/Weekbind lesson): unminified
            // Compose methods can exceed the 255-register dex guard.
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    // Shevery native API, exact-pinned (spec §5.3), primary backend.
    implementation(libs.shevery.api)
    implementation(libs.shevery.provider)
    // Shizuku legacy fallback (spec §5.4): the pinned Shevery artifacts
    // already bundle the legacy rikka.shizuku client (Shizuku +
    // ShizukuProvider + aidl/shared), unified with the native state.
    // Adding dev.rikka.shizuku:13.1.5 alongside duplicates every class
    // and manifest namespace and fails the build (proven in CI), so the
    // legacy route uses the bundled, checksum-pinned client.

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    androidTestImplementation(libs.androidx.junit)
}

// Permanent release guard: verify no DEX method exceeds 255 registers.
tasks.register<Exec>("checkDexRegisters") {
    group = "verification"
    description = "Scans compiled release APK DEX files to verify every method uses <= 255 registers."
    dependsOn("assembleRelease")
    commandLine(
        "python3",
        "${rootProject.projectDir}/scripts/check_dex_registers.py",
        "${layout.buildDirectory.get()}/outputs/apk/release"
    )
}
