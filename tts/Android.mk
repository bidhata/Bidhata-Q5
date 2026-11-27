LOCAL_PATH := $(call my-dir)

# Bidhata Voice (system text-to-speech engine), built by tts/tools/build.sh (Gradle) before the ROM.
# A plain system app signed with the platform key; it needs no privileged permission. sherpa-onnx's
# native libraries stay inside the APK, stored and page-aligned, and Android 6 loads them from there
# (LoadedApk adds apk!/lib/<abi> to the library path; system apps are never extracted).
include $(CLEAR_VARS)
LOCAL_MODULE := BidhataVoice
LOCAL_MODULE_CLASS := APPS
LOCAL_MODULE_SUFFIX := $(COMMON_ANDROID_PACKAGE_SUFFIX)
LOCAL_SRC_FILES := app/build/outputs/apk/release/app-release-unsigned.apk
LOCAL_CERTIFICATE := platform
LOCAL_DEX_PREOPT := false
include $(BUILD_PREBUILT)
