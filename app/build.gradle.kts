plugins {
    id("com.android.application")
}

android {
    namespace = "com.agy"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.agy"
        minSdk = 24
        targetSdk = 28
        versionCode = 62
        versionName = "2.42.0"

        buildConfigField("int", "PORT", "45157")
        buildConfigField("String", "CORE_VERSION", "\"2.42.0\"")
        buildConfigField("int", "MIN_API", "24")
        buildConfigField("String", "OAUTH_SCHEME", "\"antigravity\"")
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debugConfig")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}
