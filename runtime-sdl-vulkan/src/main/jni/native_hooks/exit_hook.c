#include "native_hooks.h"
#include "mcl_env.h"
#include "log.h"

#include <android/api-level.h>
#include <bytehook.h>
#include <dlfcn.h>
#include <jni.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdlib.h>

static _Atomic bool s_exit_tripped = false;
static int s_exit_code = 0;

typedef void (*exit_func_t)(int);

static void custom_exit(int code) {
    s_exit_code = code;
    BYTEHOOK_CALL_PREV(custom_exit, exit_func_t, code);
    BYTEHOOK_POP_STACK();
}

static void custom_atexit(void) {
    if (atomic_exchange(&s_exit_tripped, true)) {
        return;
    }
    mcl_nominal_exit(s_exit_code);
}

static void create_all_hooks(bytehook_hook_all_t hook_all) {
    hook_all(NULL, "exit", (void *) &custom_exit, NULL, NULL);
    if (android_get_device_api_level() < 29) {
        create_chmod_hooks(hook_all);
    }
    create_sdl_hooks(hook_all);
    create_sdl_dlopen_hooks(hook_all);
}

static bool init_bytehook(void) {
    void *bh = dlopen("libbytehook.so", RTLD_NOW);
    if (bh == NULL) {
        MCL_ERR("Failed to dlopen libbytehook.so: %s", dlerror());
        return false;
    }

    int (*bh_init)(int, bool) = (int (*)(int, bool)) dlsym(bh, "bytehook_init");
    bytehook_hook_all_t bh_hook_all = (bytehook_hook_all_t) dlsym(bh, "bytehook_hook_all");
    if (bh_init == NULL || bh_hook_all == NULL) {
        MCL_ERR("Missing bytehook symbols");
        dlclose(bh);
        return false;
    }

    int status = bh_init(BYTEHOOK_MODE_AUTOMATIC, false);
    if (status != BYTEHOOK_STATUS_CODE_OK) {
        MCL_ERR("bytehook_init failed: %d", status);
        dlclose(bh);
        return false;
    }

    create_all_hooks(bh_hook_all);
    return true;
}

JNIEXPORT void JNICALL
Java_com_moderncraft_runtime_RuntimeBridge_nativeInitializeHooks(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    if (!init_bytehook()) {
        MCL_ERR("Native hooks initialization failed");
    }
    atexit(custom_atexit);
}
