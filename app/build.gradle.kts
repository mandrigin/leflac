plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "app.nogarbo.leflac"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "app.nogarbo.leflac"
        minSdk = 34
        targetSdk = 34
        versionCode = 13
        versionName = "1.5.2"

        // NDK r27 needs this for 16 KB ELF alignment on both 64-bit ABIs.
        externalNativeBuild.cmake.arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }


    flavorDimensions += "output"
    productFlavors {
        create("offline") {
            dimension = "output"
            applicationIdSuffix = ".offline"
            manifestPlaceholders["peerId"] = "app.nogarbo.leflac"
            externalNativeBuild.cmake.arguments += "-DLE_AIRPLAY=OFF"
        }
        create("airplay") {
            dimension = "output"
            manifestPlaceholders["peerId"] = "app.nogarbo.leflac.offline"
            externalNativeBuild.cmake.arguments += "-DLE_AIRPLAY=ON"
        }
    }

    sourceSets["airplay"].apply {
        java.srcDir("../sender/src/main/java")
        assets.srcDir("../sender/src/main/assets")
    }

    sourceSets["offline"].java.srcDir("../direct/src/main/java")

    buildTypes {
        release {
            // Explicit opt-in for GitHub sideload upgrades from the existing APKs.
            if (providers.gradleProperty("sideload").orNull == "true") {
                signingConfig = signingConfigs.getByName("debug")
            }
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    buildFeatures {
        compose = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
    }
}

dependencies {

    val media3Version = "1.10.1"

    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0") // For ListenableFuture.await()
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("com.google.code.gson:gson:2.11.0")
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))
    implementation("com.github.wendykierp:JTransforms:3.1") // Fast FFT Library (Performance Opt)
    implementation("androidx.media3:media3-exoplayer:$media3Version")
    implementation("androidx.media3:media3-ui:$media3Version")
    implementation("androidx.media3:media3-exoplayer-dash:$media3Version")
    implementation("androidx.media3:media3-session:$media3Version")
    // Note: Assuming flac extension is bundled or we use core software decoder if native not available. 
    // For 'extension-flac', manual compilation is often required, so we stick to software decoding in core for simplicity unless instructed.
    
    // Room
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    // kapt("androidx.room:room-compiler:2.6.1") // avoiding kapt for speed if possible, but might need ksp
    
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation(platform("androidx.compose:compose-bom:2026.06.01"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
