#include "native_hooks.h"
#include "mcl_env.h"
#include "log.h"

#include <bytehook.h>
#include <dlfcn.h>
#include <jni.h>
#include <stdatomic.h>
#include <string.h>

typedef void *(*dlsym_func_t)(void *handle, const char *symbol);
typedef jint (*jni_on_load_func_t)(JavaVM *vm, void *reserved);

static _Atomic(void *) s_sdl_handle = NULL;
static _Atomic(jni_on_load_func_t) s_orig_sdl_jni_onload = NULL;

static jint isolated_sdl_jni_onload(JavaVM *vm, void *reserved) {
    jni_on_load_func_t orig = atomic_load(&s_orig_sdl_jni_onload);
    if (orig != NULL && mcl_env->dalvikJavaVMPtr == vm) {
        return orig(vm, reserved);
    }
    return JNI_VERSION_1_4;
}

static void *get_sdl_handle_noload(void) {
    void *cached = atomic_load(&s_sdl_handle);
    if (cached != NULL) {
        return cached;
    }
    void *probe = dlopen("libSDL3.so", RTLD_NOLOAD);
    if (probe != NULL) {
        dlclose(probe);
        void *expected = NULL;
        atomic_compare_exchange_strong(&s_sdl_handle, &expected, probe);
        return atomic_load(&s_sdl_handle);
    }
    return NULL;
}

static void *custom_dlsym(void *handle, const char *symbol) {
    void *result = BYTEHOOK_CALL_PREV(custom_dlsym, dlsym_func_t, handle, symbol);
    BYTEHOOK_POP_STACK();

    if (result == NULL || symbol == NULL) {
        return result;
    }

    if (strcmp(symbol, "JNI_OnLoad") == 0) {
        void *sdlHandle = get_sdl_handle_noload();
        if (sdlHandle != NULL && handle == sdlHandle) {
            atomic_store(&s_orig_sdl_jni_onload, (jni_on_load_func_t) result);
            return (void *) isolated_sdl_jni_onload;
        }
        return result;
    }

    if (strncmp(symbol, "SDL_", 4) == 0) {
        void *proxy = sdlDlsymProxy(symbol, result);
        if (proxy != NULL) {
            return proxy;
        }
    }
    return result;
}

void create_sdl_dlopen_hooks(bytehook_hook_all_t hook_all) {
    if (hook_all == NULL) return;
    hook_all(NULL, "dlsym", (void *) custom_dlsym, NULL, NULL);
}
