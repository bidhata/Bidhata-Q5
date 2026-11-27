plugins { id("com.android.application") }

android {
    namespace = "org.bidhata.player"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.bidhata.player"
        minSdk = 23
        // the Q5 runs Android 6.0
        targetSdk = 23
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += listOf("armeabi-v7a") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
