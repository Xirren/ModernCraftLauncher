// Pure SDL3 + Vulkan native hooks for ModernCraftLauncher.
// Distilled from FCL / ZalithLauncher2 feat/sdl3 (all EGL/OpenGL paths removed).
#include "native_hooks.h"
#include "mcl_env.h"
#include "log.h"

#include <bytehook.h>
#include <dlfcn.h>
#include <jni.h>
#include <limits.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

typedef uint32_t SDL_InitFlags;
typedef uint64_t SDL_WindowFlags;
typedef struct SDL_Window SDL_Window;

typedef bool (*sdlInitSubSystem_t)(SDL_InitFlags);
typedef bool (*sdlSetHint_t)(const char *, const char *);
typedef void (*sdlSetError_t)(const char *, ...);
typedef const char *(*sdlGetError_t)(void);
typedef SDL_Window *(*sdlGetWindowFromEvent_t)(const void *);
typedef SDL_Window *(*sdlGetWindowFromID_t)(uint32_t);
typedef void *(*sdlLoadObject_t)(const char *);
typedef void (*sdlUnloadObject_t)(void *);
typedef SDL_Window *(*sdlCreateWindow_t)(const char *, int, int, SDL_WindowFlags);
typedef SDL_Window *(*sdlCreateWindowWithProperties_t)(uint32_t);
typedef void (*sdlDestroyWindow_t)(SDL_Window *);
typedef bool (*sdlSetWindowSize_t)(SDL_Window *, int, int);
typedef bool (*sdlSetWindowRelativeMouseMode_t)(SDL_Window *, bool);
typedef bool (*sdlStartTextInput_t)(SDL_Window *);
typedef bool (*sdlStopTextInput_t)(SDL_Window *);

static pthread_mutex_t sWindowLock = PTHREAD_MUTEX_INITIALIZER;
static pthread_rwlock_t sWindowLifetimeLock = PTHREAD_RWLOCK_INITIALIZER;
static SDL_Window *sLastEventWindow = NULL;
static SDL_Window *sPrimaryWindow = NULL;
static size_t sPrimaryWindowExtraRefs = 0;

static void *resolve_sdl_sym(const char *name) {
    void *h = dlopen("libSDL3.so", RTLD_NOLOAD);
    if (h == NULL) return NULL;
    void *sym = dlsym(h, name);
    dlclose(h);
    return sym;
}

static bool release_primary_window(SDL_Window *window) {
    pthread_mutex_lock(&sWindowLock);
    bool shouldDestroy = true;
    if (window == sPrimaryWindow) {
        if (sPrimaryWindowExtraRefs > 0) {
            --sPrimaryWindowExtraRefs;
            shouldDestroy = false;
        } else {
            sPrimaryWindow = NULL;
        }
    }
    if (shouldDestroy && sLastEventWindow == window) {
        sLastEventWindow = NULL;
    }
    pthread_mutex_unlock(&sWindowLock);
    return shouldDestroy;
}

static SDL_Window *try_reuse_primary_window(void) {
    pthread_mutex_lock(&sWindowLock);
    SDL_Window *wnd = sPrimaryWindow;
    if (wnd != NULL) {
        ++sPrimaryWindowExtraRefs;
        size_t refs = sPrimaryWindowExtraRefs;
        pthread_mutex_unlock(&sWindowLock);
        MCL_LOG("SDL_Hook: reusing primary window %p (extraRefs=%zu)", wnd, refs);
        return wnd;
    }
    pthread_mutex_unlock(&sWindowLock);
    return NULL;
}

static void record_primary_window(SDL_Window *wnd) {
    if (wnd == NULL) return;
    pthread_mutex_lock(&sWindowLock);
    if (sPrimaryWindow == NULL) {
        sPrimaryWindow = wnd;
    }
    pthread_mutex_unlock(&sWindowLock);
}

static SDL_Window *update_or_fallback_event_window(SDL_Window *w) {
    pthread_mutex_lock(&sWindowLock);
    if (w != NULL) {
        sLastEventWindow = w;
    } else if (sLastEventWindow != NULL) {
        w = sLastEventWindow;
    }
    pthread_mutex_unlock(&sWindowLock);
    return w;
}

bool mcl_sdl_set_text_input_active(bool active) {
    pthread_rwlock_rdlock(&sWindowLifetimeLock);
    pthread_mutex_lock(&sWindowLock);
    SDL_Window *wnd = sPrimaryWindow != NULL ? sPrimaryWindow : sLastEventWindow;
    pthread_mutex_unlock(&sWindowLock);
    if (wnd == NULL) {
        pthread_rwlock_unlock(&sWindowLifetimeLock);
        return false;
    }
    bool ok = false;
    if (active) {
        sdlStartTextInput_t startFn = (sdlStartTextInput_t) resolve_sdl_sym("SDL_StartTextInput");
        ok = startFn != NULL && startFn(wnd);
    } else {
        sdlStopTextInput_t stopFn = (sdlStopTextInput_t) resolve_sdl_sym("SDL_StopTextInput");
        ok = stopFn != NULL && stopFn(wnd);
    }
    pthread_rwlock_unlock(&sWindowLifetimeLock);
    return ok;
}

static void *resolve_shared_vulkan_handle(void) {
    const char *vkptr = getenv("VULKAN_PTR");
    if (vkptr != NULL && vkptr[0] != '\0') {
        void *handle = (void *) (uintptr_t) strtoull(vkptr, NULL, 16);
        if (handle != NULL) return handle;
    }
    return mcl_load_vulkan_loader();
}

static bool sdl_init_subsystem_prepare(SDL_InitFlags flags) {
    JNIEnv *dvm_env = mcl_get_attached_env(mcl_env->dalvikJavaVMPtr);
    if (dvm_env == NULL) {
        sdlSetError_t setError = (sdlSetError_t) resolve_sdl_sym("SDL_SetError");
        if (setError != NULL) {
            setError("Failed to attach Dalvik JNIEnv for SDL launcher integration");
        }
        return false;
    }

    jint safeFlags = (flags > INT32_MAX) ? -1 : (jint) flags;
    int actions[2] = {ACTION_INIT_LAUNCHER_INTEGRATION, safeFlags};
    mcl_notify_launcher(dvm_env, NOTIF_TYPE_SDL, actions, 2);

    sdlSetHint_t setHint = (sdlSetHint_t) resolve_sdl_sym("SDL_SetHint");
    if (setHint != NULL) {
        setHint("SDL_RETURN_KEY_HIDES_IME", "true");
        setHint("SDL_ENABLE_SCREEN_KEYBOARD", "1");
        setHint("SDL_ORIENTATIONS", "LandscapeLeft LandscapeRight");
    }
    return true;
}

// --- ByteHook GOT interceptors ---

static bool custom_SDL_Init(SDL_InitFlags flags) {
    if (!sdl_init_subsystem_prepare(flags)) {
        BYTEHOOK_POP_STACK();
        return false;
    }
    bool r = BYTEHOOK_CALL_PREV(custom_SDL_Init, sdlInitSubSystem_t, flags);
    if (!r) {
        sdlGetError_t getErr = (sdlGetError_t) resolve_sdl_sym("SDL_GetError");
        MCL_ERR("SDL_Init failed: %s", getErr ? getErr() : "unknown");
    }
    BYTEHOOK_POP_STACK();
    return r;
}

static bool custom_SDL_InitSubSystem(SDL_InitFlags flags) {
    if (!sdl_init_subsystem_prepare(flags)) {
        BYTEHOOK_POP_STACK();
        return false;
    }
    bool r = BYTEHOOK_CALL_PREV(custom_SDL_InitSubSystem, sdlInitSubSystem_t, flags);
    if (!r) {
        sdlGetError_t getErr = (sdlGetError_t) resolve_sdl_sym("SDL_GetError");
        MCL_ERR("SDL_InitSubSystem failed: %s", getErr ? getErr() : "unknown");
    }
    BYTEHOOK_POP_STACK();
    return r;
}

static SDL_Window *custom_SDL_CreateWindow(const char *title, int w, int h, SDL_WindowFlags flags) {
    SDL_Window *reused = try_reuse_primary_window();
    if (reused != NULL) {
        BYTEHOOK_POP_STACK();
        return reused;
    }
    SDL_Window *wnd = BYTEHOOK_CALL_PREV(custom_SDL_CreateWindow, sdlCreateWindow_t, title, w, h, flags);
    record_primary_window(wnd);
    BYTEHOOK_POP_STACK();
    return wnd;
}

static SDL_Window *custom_SDL_CreateWindowWithProperties(uint32_t props) {
    SDL_Window *reused = try_reuse_primary_window();
    if (reused != NULL) {
        BYTEHOOK_POP_STACK();
        return reused;
    }
    SDL_Window *wnd = BYTEHOOK_CALL_PREV(custom_SDL_CreateWindowWithProperties, sdlCreateWindowWithProperties_t, props);
    record_primary_window(wnd);
    BYTEHOOK_POP_STACK();
    return wnd;
}

static void custom_SDL_DestroyWindow(SDL_Window *window) {
    pthread_rwlock_wrlock(&sWindowLifetimeLock);
    if (release_primary_window(window)) {
        BYTEHOOK_CALL_PREV(custom_SDL_DestroyWindow, sdlDestroyWindow_t, window);
    }
    pthread_rwlock_unlock(&sWindowLifetimeLock);
    BYTEHOOK_POP_STACK();
}

static SDL_Window *custom_SDL_GetWindowFromEvent(const void *event) {
    SDL_Window *w = BYTEHOOK_CALL_PREV(custom_SDL_GetWindowFromEvent, sdlGetWindowFromEvent_t, event);
    w = update_or_fallback_event_window(w);
    BYTEHOOK_POP_STACK();
    return w;
}

static SDL_Window *custom_SDL_GetWindowFromID(uint32_t id) {
    SDL_Window *w = BYTEHOOK_CALL_PREV(custom_SDL_GetWindowFromID, sdlGetWindowFromID_t, id);
    w = update_or_fallback_event_window(w);
    BYTEHOOK_POP_STACK();
    return w;
}

static void *custom_SDL_LoadObject(const char *path) {
    if (path != NULL && strstr(path, "libvulkan") != NULL) {
        void *vk = resolve_shared_vulkan_handle();
        if (vk != NULL) {
            BYTEHOOK_POP_STACK();
            return vk;
        }
    }
    void *r = BYTEHOOK_CALL_PREV(custom_SDL_LoadObject, sdlLoadObject_t, path);
    BYTEHOOK_POP_STACK();
    return r;
}

static void custom_SDL_UnloadObject(void *handle) {
    const char *vkptr = getenv("VULKAN_PTR");
    if (vkptr != NULL && vkptr[0] != '\0') {
        void *vk = (void *) (uintptr_t) strtoull(vkptr, NULL, 16);
        if (handle == vk) {
            BYTEHOOK_POP_STACK();
            return;
        }
    }
    BYTEHOOK_CALL_PREV(custom_SDL_UnloadObject, sdlUnloadObject_t, handle);
    BYTEHOOK_POP_STACK();
}

static bool custom_SDL_SetWindowSize(SDL_Window *window, int w, int h) {
    (void) window;
    (void) w;
    (void) h;
    BYTEHOOK_POP_STACK();
    return true;
}

static void notify_relative_mouse(bool enabled) {
    JNIEnv *dvm_env = mcl_get_attached_env(mcl_env->dalvikJavaVMPtr);
    if (dvm_env != NULL) {
        int actions[2] = {ACTION_SET_RELATIVE_MOUSE, enabled ? 1 : 0};
        mcl_notify_launcher(dvm_env, NOTIF_TYPE_SDL, actions, 2);
    }
}

static bool custom_SDL_SetWindowRelativeMouseMode(SDL_Window *window, bool enabled) {
    bool r = BYTEHOOK_CALL_PREV(custom_SDL_SetWindowRelativeMouseMode, sdlSetWindowRelativeMouseMode_t, window, enabled);
    notify_relative_mouse(enabled);
    BYTEHOOK_POP_STACK();
    return r;
}

void create_sdl_hooks(bytehook_hook_all_t hook_all) {
    hook_all(NULL, "SDL_Init", (void *) &custom_SDL_Init, NULL, NULL);
    hook_all(NULL, "SDL_InitSubSystem", (void *) &custom_SDL_InitSubSystem, NULL, NULL);
    hook_all(NULL, "SDL_CreateWindow", (void *) &custom_SDL_CreateWindow, NULL, NULL);
    hook_all(NULL, "SDL_CreateWindowWithProperties", (void *) &custom_SDL_CreateWindowWithProperties, NULL, NULL);
    hook_all(NULL, "SDL_DestroyWindow", (void *) &custom_SDL_DestroyWindow, NULL, NULL);
    hook_all(NULL, "SDL_GetWindowFromEvent", (void *) &custom_SDL_GetWindowFromEvent, NULL, NULL);
    hook_all(NULL, "SDL_GetWindowFromID", (void *) &custom_SDL_GetWindowFromID, NULL, NULL);
    hook_all(NULL, "SDL_LoadObject", (void *) &custom_SDL_LoadObject, NULL, NULL);
    hook_all(NULL, "SDL_UnloadObject", (void *) &custom_SDL_UnloadObject, NULL, NULL);
    hook_all(NULL, "SDL_SetWindowSize", (void *) &custom_SDL_SetWindowSize, NULL, NULL);
    hook_all(NULL, "SDL_SetWindowRelativeMouseMode", (void *) &custom_SDL_SetWindowRelativeMouseMode, NULL, NULL);
    MCL_LOG("Pure Vulkan SDL3 hooks installed");
}

// --- dlsym-level proxies for LWJGL org.lwjgl.sdl ---

static _Atomic(sdlInitSubSystem_t) realSdlInit = NULL;
static _Atomic(sdlInitSubSystem_t) realSdlInitSubSystem = NULL;
static _Atomic(sdlCreateWindow_t) realSdlCreateWindow = NULL;
static _Atomic(sdlCreateWindowWithProperties_t) realSdlCreateWindowWithProperties = NULL;
static _Atomic(sdlDestroyWindow_t) realSdlDestroyWindow = NULL;
static _Atomic(sdlGetWindowFromEvent_t) realSdlGetWindowFromEvent = NULL;
static _Atomic(sdlGetWindowFromID_t) realSdlGetWindowFromID = NULL;
static _Atomic(sdlLoadObject_t) realSdlLoadObject = NULL;
static _Atomic(sdlUnloadObject_t) realSdlUnloadObject = NULL;
static _Atomic(sdlSetWindowRelativeMouseMode_t) realSdlSetWindowRelativeMouseMode = NULL;

static bool proxy_SDL_Init(SDL_InitFlags flags) {
    if (!sdl_init_subsystem_prepare(flags)) return false;
    sdlInitSubSystem_t fn = atomic_load(&realSdlInit);
    bool res = fn ? fn(flags) : false;
    if (!res) {
        sdlGetError_t getErr = (sdlGetError_t) resolve_sdl_sym("SDL_GetError");
        MCL_ERR("proxy SDL_Init failed: %s", getErr ? getErr() : "unknown");
    }
    return res;
}

static bool proxy_SDL_InitSubSystem(SDL_InitFlags flags) {
    if (!sdl_init_subsystem_prepare(flags)) return false;
    sdlInitSubSystem_t fn = atomic_load(&realSdlInitSubSystem);
    bool res = fn ? fn(flags) : false;
    if (!res) {
        sdlGetError_t getErr = (sdlGetError_t) resolve_sdl_sym("SDL_GetError");
        MCL_ERR("proxy SDL_InitSubSystem failed: %s", getErr ? getErr() : "unknown");
    }
    return res;
}

static SDL_Window *proxy_SDL_CreateWindow(const char *title, int w, int h, SDL_WindowFlags flags) {
    SDL_Window *reused = try_reuse_primary_window();
    if (reused != NULL) return reused;
    sdlCreateWindow_t fn = atomic_load(&realSdlCreateWindow);
    SDL_Window *wnd = fn ? fn(title, w, h, flags) : NULL;
    record_primary_window(wnd);
    return wnd;
}

static SDL_Window *proxy_SDL_CreateWindowWithProperties(uint32_t props) {
    SDL_Window *reused = try_reuse_primary_window();
    if (reused != NULL) return reused;
    sdlCreateWindowWithProperties_t fn = atomic_load(&realSdlCreateWindowWithProperties);
    SDL_Window *wnd = fn ? fn(props) : NULL;
    record_primary_window(wnd);
    return wnd;
}

static void proxy_SDL_DestroyWindow(SDL_Window *window) {
    pthread_rwlock_wrlock(&sWindowLifetimeLock);
    if (release_primary_window(window)) {
        sdlDestroyWindow_t fn = atomic_load(&realSdlDestroyWindow);
        if (fn) fn(window);
    }
    pthread_rwlock_unlock(&sWindowLifetimeLock);
}

static SDL_Window *proxy_SDL_GetWindowFromEvent(const void *event) {
    sdlGetWindowFromEvent_t fn = atomic_load(&realSdlGetWindowFromEvent);
    SDL_Window *w = fn ? fn(event) : NULL;
    return update_or_fallback_event_window(w);
}

static SDL_Window *proxy_SDL_GetWindowFromID(uint32_t id) {
    sdlGetWindowFromID_t fn = atomic_load(&realSdlGetWindowFromID);
    SDL_Window *w = fn ? fn(id) : NULL;
    return update_or_fallback_event_window(w);
}

static void *proxy_SDL_LoadObject(const char *path) {
    if (path != NULL && strstr(path, "libvulkan") != NULL) {
        void *vk = resolve_shared_vulkan_handle();
        if (vk != NULL) return vk;
    }
    sdlLoadObject_t fn = atomic_load(&realSdlLoadObject);
    return fn ? fn(path) : NULL;
}

static void proxy_SDL_UnloadObject(void *handle) {
    const char *vkptr = getenv("VULKAN_PTR");
    if (vkptr != NULL && vkptr[0] != '\0') {
        void *vk = (void *) (uintptr_t) strtoull(vkptr, NULL, 16);
        if (handle == vk) return;
    }
    sdlUnloadObject_t fn = atomic_load(&realSdlUnloadObject);
    if (fn) fn(handle);
}

static bool proxy_SDL_SetWindowSize(SDL_Window *window, int w, int h) {
    (void) window;
    (void) w;
    (void) h;
    return true;
}

static bool proxy_SDL_SetWindowRelativeMouseMode(SDL_Window *window, bool enabled) {
    sdlSetWindowRelativeMouseMode_t fn = atomic_load(&realSdlSetWindowRelativeMouseMode);
    bool r = fn ? fn(window, enabled) : true;
    notify_relative_mouse(enabled);
    return r;
}

void *sdlDlsymProxy(const char *symbol, void *real) {
    if (strcmp(symbol, "SDL_Init") == 0) {
        sdlInitSubSystem_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlInit, &expected, (sdlInitSubSystem_t) real);
        return (void *) proxy_SDL_Init;
    }
    if (strcmp(symbol, "SDL_InitSubSystem") == 0) {
        sdlInitSubSystem_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlInitSubSystem, &expected, (sdlInitSubSystem_t) real);
        return (void *) proxy_SDL_InitSubSystem;
    }
    if (strcmp(symbol, "SDL_CreateWindow") == 0) {
        sdlCreateWindow_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlCreateWindow, &expected, (sdlCreateWindow_t) real);
        return (void *) proxy_SDL_CreateWindow;
    }
    if (strcmp(symbol, "SDL_CreateWindowWithProperties") == 0) {
        sdlCreateWindowWithProperties_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlCreateWindowWithProperties, &expected, (sdlCreateWindowWithProperties_t) real);
        return (void *) proxy_SDL_CreateWindowWithProperties;
    }
    if (strcmp(symbol, "SDL_DestroyWindow") == 0) {
        sdlDestroyWindow_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlDestroyWindow, &expected, (sdlDestroyWindow_t) real);
        return (void *) proxy_SDL_DestroyWindow;
    }
    if (strcmp(symbol, "SDL_GetWindowFromEvent") == 0) {
        sdlGetWindowFromEvent_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlGetWindowFromEvent, &expected, (sdlGetWindowFromEvent_t) real);
        return (void *) proxy_SDL_GetWindowFromEvent;
    }
    if (strcmp(symbol, "SDL_GetWindowFromID") == 0) {
        sdlGetWindowFromID_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlGetWindowFromID, &expected, (sdlGetWindowFromID_t) real);
        return (void *) proxy_SDL_GetWindowFromID;
    }
    if (strcmp(symbol, "SDL_LoadObject") == 0) {
        sdlLoadObject_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlLoadObject, &expected, (sdlLoadObject_t) real);
        return (void *) proxy_SDL_LoadObject;
    }
    if (strcmp(symbol, "SDL_UnloadObject") == 0) {
        sdlUnloadObject_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlUnloadObject, &expected, (sdlUnloadObject_t) real);
        return (void *) proxy_SDL_UnloadObject;
    }
    if (strcmp(symbol, "SDL_SetWindowSize") == 0) {
        return (void *) proxy_SDL_SetWindowSize;
    }
    if (strcmp(symbol, "SDL_SetWindowRelativeMouseMode") == 0) {
        sdlSetWindowRelativeMouseMode_t expected = NULL;
        atomic_compare_exchange_strong(&realSdlSetWindowRelativeMouseMode, &expected, (sdlSetWindowRelativeMouseMode_t) real);
        return (void *) proxy_SDL_SetWindowRelativeMouseMode;
    }
    return NULL;
}
