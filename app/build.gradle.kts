plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
}

android {
    namespace = "com.youku.tv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.youku.tv"
        minSdk = 21
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    // release 签名：keystore 与密码随仓库分发，仅用于个人项目自动出包，勿用于正式发布
    signingConfigs {
        create("release") {
            storeFile = file("youkutv.jks")
            storePassword = "youkutv2026"
            keyAlias = "youkutv"
            keyPassword = "youkutv2026"
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // debug 默认用 SDK 自带 debug.keystore，本身已签名，无需在此配置
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    // TV (Leanback) UI
    implementation("androidx.leanback:leanback:1.0.0")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.6.1")

    // Player (Media3 / ExoPlayer) — HLS
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")

    // Network
    // 注：不引入 jsoup —— 部分电视（TCL 等）系统框架预装老版 jsoup，
    // 系统类加载器优先级更高会引发 NoSuchMethodError，HTML 解析改用纯正则
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Persistence
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")

    // QR code generation (扫码登录)
    implementation("com.google.zxing:core:3.5.2")

    // Image loading
    implementation("com.github.bumptech.glide:glide:4.16.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
}
