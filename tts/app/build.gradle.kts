plugins { id("com.android.application") }

android {
    namespace = "org.bidhata.voice"
    compileSdk = 36
    defaultConfig {
        applicationId = "org.bidhata.voice"
        minSdk = 23
        // Android 5.1 permission model: as a system app every permission is granted at install
        // (the Q5 itself runs 6.0)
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

// Without sherpa-onnx's libraries the APK builds fine and then cannot speak; stop here instead.
val checkSherpaLibs = tasks.register("checkSherpaLibs") {
    val dir = layout.projectDirectory.dir("src/main/jniLibs/armeabi-v7a")
    doLast {
        for (lib in listOf("libsherpa-onnx-jni.so", "libonnxruntime.so")) {
            if (!dir.file(lib).asFile.isFile) {
                throw GradleException("$lib missing in ${dir.asFile}: run tools/fetch-sherpa.sh first")
            }
        }
    }
}
tasks.named("preBuild") { dependsOn(checkSherpaLibs) }
