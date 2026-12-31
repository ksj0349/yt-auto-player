plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.ksj.ytautoplayer"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.ksj.ytautoplayer"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "1.5.0"
    }

    signingConfigs {
        // GitHub Actions 러너는 매 실행마다 새 디버그 키를 만들어 서명이 바뀌었고,
        // 그래서 새 APK를 이전 APK 위에 덮어 설치(업데이트)할 수 없었다.
        // 저장소에 둔 테스트용 키로 고정해 빌드끼리 같은 서명을 쓴다.
        // 배포용 키가 아니며 스토어 업로드에는 쓰지 않는다.
        create("ciDebug") {
            storeFile = rootProject.file("keystore/ci-debug.p12")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeType = "PKCS12"
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("ciDebug")
        }
        release {
            isMinifyEnabled = false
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

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = false
        viewBinding = false
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        resources {
            excludes += "/META-INF/AL2.0"
            excludes += "/META-INF/LGPL2.1"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE"
            excludes += "/META-INF/NOTICE"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.webkit:webkit:1.11.0")
    implementation("androidx.car.app:app:1.4.0")
    implementation("androidx.car.app:app-projected:1.4.0")
}
