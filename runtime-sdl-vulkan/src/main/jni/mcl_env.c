#include "mcl_env.h"
#include "log.h"

#include <stdlib.h>

static mcl_env_t s_mcl_env = {0};
mcl_env_t *mcl_env = &s_mcl_env;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    // Ignore subsequent JNI_OnLoad calls from the embedded OpenJDK JVM
    if (mcl_env->dalvikJavaVMPtr != NULL) {
        return JNI_VERSION_1_6;
    }
    mcl_env->dalvikJavaVMPtr = vm;

    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **) &env, JNI_VERSION_1_6) != JNI_OK || env == NULL) {
        return JNI_VERSION_1_6;
    }

    jclass localBridge = (*env)->FindClass(env, "com/moderncraft/runtime/RuntimeBridge");
    if (localBridge != NULL) {
        mcl_env->bridgeClazz = (*env)->NewGlobalRef(env, localBridge);
        mcl_env->method_notifyLauncher = (*env)->GetStaticMethodID(
                env, mcl_env->bridgeClazz, "onNativeNotify", "(I[I)Z");
        (*env)->DeleteLocalRef(env, localBridge);
    } else {
        (*env)->ExceptionClear(env);
        MCL_ERR("JNI_OnLoad: failed to find com/moderncraft/runtime/RuntimeBridge");
    }

    return JNI_VERSION_1_6;
}
