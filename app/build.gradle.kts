plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.mca.rho"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.mca.rho"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

}


dependencies {

    //noinspection UseTomlInstead
    implementation ("androidx.sqlite:sqlite-ktx:2.6.2")
    implementation ("androidx.core:core-ktx:1.18.0")
    implementation ("androidx.appcompat:appcompat:1.7.1")
    implementation ("com.google.android.material:material:1.14.0")
    implementation ("androidx.security:security-crypto:1.1.0")
    implementation ("com.android.tools.build:aapt2:9.2.1-15009934")

}