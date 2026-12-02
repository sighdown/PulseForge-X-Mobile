plugins {
    id("com.android.application")
}

android {
    namespace = "com.lactoone.marginwidget"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lactoone.marginwidget"
        minSdk = 26
        targetSdk = 36
        versionCode = 6
        versionName = "6.0"
    }

    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
