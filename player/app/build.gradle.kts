plugins { id("com.android.application") }

android {
    namespace = "org.bidhata.player"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.bidhata.player"
        minSdk = 23
        // Android 5.1 permission model: as a system app every permission is granted at install,
        // so the player never stops to ask (the Q5 itself runs 6.0)
        targetSdk = 22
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
