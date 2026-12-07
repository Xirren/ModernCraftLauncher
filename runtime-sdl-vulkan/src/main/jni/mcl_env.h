#ifndef MCL_ENV_H
#define MCL_ENV_H

#include <jni.h>
#include <stdbool.h>
#include <stdint.h>

#define NOTIF_TYPE_SDL 1
#define ACTION_INIT_LAUNCHER_INTEGRATION 1
#define ACTION_SET_RELATIVE_MOUSE 2

typedef struct {
    JavaVM *dalvikJavaVMPtr;
    jclass bridgeClazz;
    jmethodID method_notifyLauncher;
    void *vulkanHandle;
} mcl_env_t;

extern mcl_env_t *mcl_env;

JNIEnv *mcl_get_attached_env(JavaVM *jvm);
bool mcl_notify_launcher(JNIEnv *dvm_env, int type, const int *actions, int len);
void *mcl_load_vulkan_loader(void);
_Noreturn void mcl_nominal_exit(int code);

#endif // MCL_ENV_H
