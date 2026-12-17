// SPDX-License-Identifier: GPL-3.0-only
#include <jni.h>

#if defined(__ANDROID__) && defined(__aarch64__)
#include <sys/auxv.h>

#ifndef HWCAP_FPHP
#define HWCAP_FPHP (1 << 9)
#endif
#ifndef HWCAP_ASIMDHP
#define HWCAP_ASIMDHP (1 << 10)
#endif
#ifndef HWCAP_ASIMDDP
#define HWCAP_ASIMDDP (1 << 20)
#endif
#endif

namespace {

jboolean has_required_cpu_features() {
#if defined(__ANDROID__) && defined(__aarch64__)
    const unsigned long hwcap = getauxval(AT_HWCAP);
    const bool has_dotprod = (hwcap & HWCAP_ASIMDDP) != 0;
    const bool has_fp16 = (hwcap & HWCAP_FPHP) != 0 && (hwcap & HWCAP_ASIMDHP) != 0;
    return (has_dotprod && has_fp16) ? JNI_TRUE : JNI_FALSE;
#else
    // Only the arm64 model library uses extra instructions; the x86_64 build
    // stays baseline.
    return JNI_TRUE;
#endif
}

jboolean JNICALL native_has_required_cpu_features(JNIEnv*, jobject) {
    return has_required_cpu_features();
}

}  // namespace

// Bind the check to this small baseline library explicitly.
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }
    jclass clazz = env->FindClass("helium314/keyboard/model/CpuFeatures");
    if (clazz == nullptr) {
        return JNI_ERR;
    }
    JNINativeMethod method = {
        const_cast<char*>("nativeHasRequiredFeatures"),
        const_cast<char*>("()Z"),
        reinterpret_cast<void*>(native_has_required_cpu_features),
    };
    if (env->RegisterNatives(clazz, &method, 1) != 0) {
        return JNI_ERR;
    }
    return JNI_VERSION_1_6;
}
