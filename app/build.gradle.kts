plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "nl.timmit147.outside"
    compileSdk = 35
    defaultConfig {
        applicationId = "nl.timmit147.outside"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
}
