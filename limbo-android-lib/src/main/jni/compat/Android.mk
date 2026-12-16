LOCAL_PATH:= $(call my-dir)

include $(CLEAR_VARS)

# NDK r30 removed this legacy helper. Allow the same explicit source path
# used by the modern SDL build, without downgrading the compiler.
ANDROID_CPUFEATURES_DIR ?= $(NDK_ROOT)/sources/android/cpufeatures
ifeq ($(wildcard $(ANDROID_CPUFEATURES_DIR)/cpu-features.c),)
  $(error Set ANDROID_CPUFEATURES_DIR to a directory containing cpu-features.c and cpu-features.h)
endif

LOCAL_SRC_FILES := \
	limbo_compat_filesystem.c \
	limbo_compat.c \
	limbo_compat_qemu.c \
	limbo_compat_signals.cpp \
	$(ANDROID_CPUFEATURES_DIR)/cpu-features.c

LOCAL_MODULE := compat-limbo

LOCAL_C_INCLUDES :=			\
	$(LOCAL_PATH)/.. \
	$(LOCAL_PATH)/signals \
	$(ANDROID_CPUFEATURES_DIR) \
	$(LOCAL_PATH)/../SDL/src \
	$(LOCAL_PATH)/../SDL/include

LOCAL_CFLAGS += -include $(LOGUTILS)
LOCAL_ARM_MODE := $(ARM_MODE)
include $(BUILD_SHARED_LIBRARY)

