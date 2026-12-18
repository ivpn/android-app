LOCAL_PATH := $(call my-dir)

# Analogous to https://github.com/android/ndk-samples/blob/master/other-builds/ndkbuild/hello-libs/app/Android.mk

# liboqs, built per ABI by ../build-liboqs.sh (buildLiboqs* tasks in ../build.gradle).
# Headers come from the same build, so they always match the library.
LIBOQS_BUILD := ../build/liboqs/$(TARGET_ARCH_ABI)

# Prebuild dirs.
include $(CLEAR_VARS)
LOCAL_MODULE := oqs
LOCAL_SRC_FILES := $(LIBOQS_BUILD)/lib/liboqs.so
LOCAL_EXPORT_C_INCLUDES := $(LOCAL_PATH)/$(LIBOQS_BUILD)/include
include $(PREBUILT_SHARED_LIBRARY)

# Create jni wrapper.
include $(CLEAR_VARS)
LOCAL_MODULE     := oqs-jni
LOCAL_C_INCLUDES := $(LOCAL_PATH)/$(LIBOQS_BUILD)/include
LOCAL_CFLAGS     += -Wall
LOCAL_SRC_FILES := $(LOCAL_PATH)/jni/handle.c $(LOCAL_PATH)/jni/KEMs.c  $(LOCAL_PATH)/jni/KeyEncapsulation.c  $(LOCAL_PATH)/jni/Rand.c  $(LOCAL_PATH)/jni/Signature.c  $(LOCAL_PATH)/jni/Sigs.c
LOCAL_LDLIBS    := -llog -landroid
LOCAL_SHARED_LIBRARIES := oqs
include $(BUILD_SHARED_LIBRARY)
