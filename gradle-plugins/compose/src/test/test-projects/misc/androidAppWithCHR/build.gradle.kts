plugins {
    id("org.jetbrains.compose")
    kotlin("plugin.compose")
    id("com.android.application")
}

android {
    namespace = "org.jetbrains.compose.chrtest"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "org.jetbrains.compose.chrtest"
        minSdk = 26
    }
}

dependencies {
    implementation(compose.runtime)
    implementation(compose.foundation)
}
