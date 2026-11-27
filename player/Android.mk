LOCAL_PATH := $(call my-dir)

# Bidhata Player, built by tools/build-player.sh (Gradle + Rust) before the ROM build.
# A system app signed with the platform key: the SD card is only writable that way on Android 6.
include $(CLEAR_VARS)
LOCAL_MODULE := BidhataPlayer
LOCAL_MODULE_CLASS := APPS
LOCAL_MODULE_SUFFIX := $(COMMON_ANDROID_PACKAGE_SUFFIX)
LOCAL_SRC_FILES := app/build/outputs/apk/release/app-release-unsigned.apk
LOCAL_CERTIFICATE := platform
LOCAL_PRIVILEGED_MODULE := true
LOCAL_DEX_PREOPT := false
include $(BUILD_PREBUILT)
