import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.google.gms.google-services") version "4.4.4"
}

android {
    namespace = "com.freeiptv.players"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.freeiptv.players.tv"
        minSdk = 24
        targetSdk = 35
        versionCode = 91
        versionName = "1.1"
        val labMode=providers.gradleProperty("syncLab").orNull=="true"
        check(!labMode || gradle.startParameter.taskNames.all{it.contains("Debug") || it.contains("Preview")})
        buildConfigField("boolean","SYNC_LAB",labMode.toString())
        buildConfigField("String","SYNC_API_KEY","\""+(System.getenv("FREEIPTV_API_KEY") ?: "")+"\"")
        buildConfigField("String","SYNC_DB","\""+(System.getenv("FREEIPTV_DATABASE") ?: "")+"\"")
    }

    flavorDimensions += "device"
    productFlavors {
        create("tv") {
            dimension = "device"
            applicationId = "com.freeiptv.players.tv"
            buildConfigField("String", "PLATFORM_LABEL", "\"Android TV\"")
        }
        create("phone") {
            dimension = "device"
            applicationId = "com.freeiptv.players.phone"
            buildConfigField("String", "PLATFORM_LABEL", "\"Android Telefon\"")
        }
    }

    signingConfigs {
        val ksPropsFile = file("${System.getProperty("user.home")}/.freeiptv-release/keystore.properties")
        if (ksPropsFile.exists()) {
            val props = Properties().apply { ksPropsFile.inputStream().use { load(it) } }
            create("release") {
                storeFile = file(props.getProperty("storeFile"))
                storePassword = props.getProperty("storePassword")
                keyAlias = props.getProperty("keyAlias")
                keyPassword = props.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ".lab91" }
        release {
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview80"
            versionNameSuffix = "-test"
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:35.3.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.google.crypto.tink:tink:1.7.0")
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")

    // Media3 ExoPlayer + Background MediaSessionService + OkHttpDataSource
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")

    // Room with KSP
    val room = "2.6.1"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")

    // Networking, Images & QR Code
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.9.0")
}

// Only production variants use real Firebase configuration.
// Offline UI tests and previews must never subscribe to the production audience.
tasks.matching { it.name.endsWith("GoogleServices") &&
    (it.name.contains("Debug") || it.name.contains("Preview")) }.configureEach { enabled = false }

// Release mode with authenticated remote Firebase client setup. Never select it implicitly.
if (providers.gradleProperty("signedNoticeFeed").orNull == "true") {
    check(!file("src/phone/google-services.json").exists() && !file("src/tv/google-services.json").exists())
    tasks.matching { it.name.endsWith("ReleaseGoogleServices") }.configureEach { enabled = false }
}
