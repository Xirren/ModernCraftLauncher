#include "mcl_env.h"
#include "log.h"

#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

extern bool mcl_sdl_set_text_input_active(bool active);

typedef void (*android_update_LD_LIBRARY_PATH_t)(const char *);

static atomic_bool s_exit_in_progress = false;
static _Atomic(jobject) s_exit_bridge = NULL;
static _Atomic(jmethodID) s_exit_method = NULL;
static _Atomic(JavaVM *) s_exit_jvm = NULL;

static pthread_mutex_t s_log_lock = PTHREAD_MUTEX_INITIALIZER;
static bool s_log_started = false;
static jobject s_log_bridge = NULL;
static jmethodID s_log_method = NULL;
static JavaVM *s_log_jvm = NULL;
static int s_log_pipe[2] = {-1, -1};

static void sanitize_modified_utf8(char *bytes) {
    char three = 0;
    while (*bytes != '\0') {
        unsigned char utf8 = (unsigned char) *(bytes++);
        three = 0;
        switch (utf8 >> 4) {
            case 0x00:
            case 0x01:
            case 0x02:
            case 0x03:
            case 0x04:
            case 0x05:
            case 0x06:
            case 0x07:
                break;
            case 0x08:
            case 0x09:
            case 0x0a:
            case 0x0b:
            case 0x0f:
                *(bytes - 1) = '?';
                break;
            case 0x0e:
                utf8 = (unsigned char) *(bytes++);
                if ((utf8 & 0xc0) != 0x80) {
                    --bytes;
                    *(bytes - 1) = '?';
                    break;
                }
                three = 1;
                // fallthrough
            case 0x0c:
            case 0x0d:
                utf8 = (unsigned char) *(bytes++);
                if ((utf8 & 0xc0) != 0x80) {
                    --bytes;
                    if (three) --bytes;
                    *(bytes - 1) = '?';
                }
                break;
        }
    }
}

static void *logger_thread(void *arg) {
    (void) arg;
    JNIEnv *env = NULL;
    if ((*s_log_jvm)->AttachCurrentThread(s_log_jvm, &env, NULL) != JNI_OK || env == NULL) {
        return NULL;
    }

    char buffer[2048];
    while (1) {
        ssize_t n = read(s_log_pipe[0], buffer, sizeof(buffer) - 1);
        if (n < 0 && errno == EINTR) {
            continue;
        }
        if (n <= 0) {
            close(s_log_pipe[0]);
            s_log_pipe[0] = -1;
            (*s_log_jvm)->DetachCurrentThread(s_log_jvm);
            return NULL;
        }
        buffer[n] = '\0';
        if (buffer[0] == '\0') continue;

        sanitize_modified_utf8(buffer);
        jstring str = (*env)->NewStringUTF(env, buffer);
        if (str != NULL) {
            pthread_mutex_lock(&s_log_lock);
            jobject bridge = s_log_bridge ? (*env)->NewLocalRef(env, s_log_bridge) : NULL;
            jmethodID method = s_log_method;
            pthread_mutex_unlock(&s_log_lock);

            if (bridge != NULL && method != NULL) {
                (*env)->CallVoidMethod(env, bridge, method, str);
                if ((*env)->ExceptionCheck(env)) {
                    (*env)->ExceptionClear(env);
                }
            }
            if (bridge != NULL) {
                (*env)->DeleteLocalRef(env, bridge);
            }
            (*env)->DeleteLocalRef(env, str);
        }
    }
}

static pthread_once_t s_detach_key_once = PTHREAD_ONCE_INIT;
static pthread_key_t s_detach_key;

static void detach_thread_destructor(void *arg) {
    JavaVM *jvm = (JavaVM *) arg;
    if (jvm != NULL) {
        (*jvm)->DetachCurrentThread(jvm);
    }
}

static void create_detach_key(void) {
    pthread_key_create(&s_detach_key, detach_thread_destructor);
}

JNIEnv *mcl_get_attached_env(JavaVM *jvm) {
    if (jvm == NULL) return NULL;
    JNIEnv *env = NULL;
    jint res = (*jvm)->GetEnv(jvm, (void **) &env, JNI_VERSION_1_6);
    if (res == JNI_EDETACHED) {
        res = (*jvm)->AttachCurrentThread(jvm, &env, NULL);
        if (res == JNI_OK) {
            pthread_once(&s_detach_key_once, create_detach_key);
            pthread_setspecific(s_detach_key, jvm);
        }
    }
    return (res == JNI_OK) ? env : NULL;
}

bool mcl_notify_launcher(JNIEnv *dvm_env, int type, const int *actions, int len) {
    if (dvm_env == NULL || mcl_env->bridgeClazz == NULL || mcl_env->method_notifyLauncher == NULL) {
        return false;
    }
    jintArray arr = (*dvm_env)->NewIntArray(dvm_env, len);
    if (arr == NULL) return false;
    (*dvm_env)->SetIntArrayRegion(dvm_env, arr, 0, len, actions);
    jboolean ok = (*dvm_env)->CallStaticBooleanMethod(
            dvm_env, mcl_env->bridgeClazz, mcl_env->method_notifyLauncher, type, arr);
    if ((*dvm_env)->ExceptionCheck(dvm_env)) {
        (*dvm_env)->ExceptionClear(dvm_env);
        ok = JNI_FALSE;
    }
    (*dvm_env)->DeleteLocalRef(dvm_env, arr);
    return ok == JNI_TRUE;
}

void *mcl_load_vulkan_loader(void) {
    if (mcl_env->vulkanHandle != NULL) {
        return mcl_env->vulkanHandle;
    }

    const char *useShim = getenv("VKSHIM_ENABLE");
    void *handle = NULL;
    if (useShim != NULL && strcmp(useShim, "1") == 0) {
        handle = dlopen("libvkshim.so", RTLD_LOCAL | RTLD_NOW);
        if (handle != NULL) {
            typedef void (*vkshim_prepare_fn)(void);
            vkshim_prepare_fn prep = (vkshim_prepare_fn) dlsym(handle, "vkshim_prepare");
            if (prep != NULL) {
                prep();
            }
            MCL_LOG("Vulkan loader: using libvkshim.so");
        } else {
            MCL_ERR("Failed to load libvkshim.so: %s, falling back to system libvulkan.so", dlerror());
        }
    }

    if (handle == NULL) {
#if defined(__aarch64__) || defined(__x86_64__)
        handle = dlopen("/system/lib64/libvulkan.so", RTLD_LOCAL | RTLD_NOW);
#else
        handle = dlopen("/system/lib/libvulkan.so", RTLD_LOCAL | RTLD_NOW);
#endif
        if (handle == NULL) {
            handle = dlopen("libvulkan.so", RTLD_LOCAL | RTLD_NOW);
        }
    }

    if (handle != NULL) {
        mcl_env->vulkanHandle = handle;
        char ptrBuf[32];
        snprintf(ptrBuf, sizeof(ptrBuf), "%llx", (unsigned long long) (uintptr_t) handle);
        setenv("VULKAN_PTR", ptrBuf, 1);
    }
    return handle;
}

_Noreturn void mcl_nominal_exit(int code) {
    if (atomic_exchange(&s_exit_in_progress, true)) {
        for (;;) {
            pause();
        }
    }

    jobject bridge = atomic_exchange(&s_exit_bridge, NULL);
    JavaVM *jvm = atomic_load(&s_exit_jvm);
    jmethodID method = atomic_load(&s_exit_method);

    if (jvm != NULL && bridge != NULL && method != NULL) {
        JNIEnv *env = mcl_get_attached_env(jvm);
        if (env != NULL) {
            (*env)->CallVoidMethod(env, bridge, method, code);
            if ((*env)->ExceptionCheck(env)) {
                (*env)->ExceptionClear(env);
            }
            (*env)->DeleteGlobalRef(env, bridge);
        }
    }
    _exit(code);
}

JNIEXPORT jint JNICALL
Java_com_moderncraft_runtime_RuntimeBridge_nativeRedirectStdio(JNIEnv *env, jobject thiz) {
    jclass cls = (*env)->GetObjectClass(env, thiz);
    jmethodID method = (*env)->GetMethodID(env, cls, "onNativeLog", "(Ljava/lang/String;)V");
    (*env)->DeleteLocalRef(env, cls);
    if (method == NULL) {
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        return 3;
    }
    JavaVM *jvm = NULL;
    if ((*env)->GetJavaVM(env, &jvm) != JNI_OK || jvm == NULL) {
        return 3;
    }
    jobject newBridge = (*env)->NewGlobalRef(env, thiz);
    if (newBridge == NULL) {
        return 3;
    }

    pthread_mutex_lock(&s_log_lock);
    jobject oldBridge = s_log_bridge;
    s_log_bridge = newBridge;
    s_log_method = method;
    s_log_jvm = jvm;
    if (s_log_started) {
        pthread_mutex_unlock(&s_log_lock);
        if (oldBridge != NULL) {
            (*env)->DeleteGlobalRef(env, oldBridge);
        }
        return 0;
    }

    int pipefd[2] = {-1, -1};
    if (pipe(pipefd) < 0) {
        s_log_bridge = oldBridge;
        pthread_mutex_unlock(&s_log_lock);
        (*env)->DeleteGlobalRef(env, newBridge);
        return 1;
    }

    setvbuf(stdout, NULL, _IOLBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);

    if (dup2(pipefd[1], STDOUT_FILENO) != STDOUT_FILENO ||
        dup2(pipefd[1], STDERR_FILENO) != STDERR_FILENO) {
        close(pipefd[0]);
        close(pipefd[1]);
        s_log_bridge = oldBridge;
        pthread_mutex_unlock(&s_log_lock);
        (*env)->DeleteGlobalRef(env, newBridge);
        return 2;
    }
    close(pipefd[1]);
    s_log_pipe[0] = pipefd[0];
    s_log_pipe[1] = -1;

    pthread_t tid;
    if (pthread_create(&tid, NULL, logger_thread, NULL) != 0) {
        close(s_log_pipe[0]);
        s_log_pipe[0] = -1;
        s_log_bridge = oldBridge;
        pthread_mutex_unlock(&s_log_lock);
        (*env)->DeleteGlobalRef(env, newBridge);
        return 4;
    }
    s_log_started = true;
    pthread_mutex_unlock(&s_log_lock);
    if (oldBridge != NULL) {
        (*env)->DeleteGlobalRef(env, oldBridge);
    }
    pthread_detach(tid);
    MCL_LOG("Log pipe ready.");
    return 0;
}

JNIEXPORT void JNICALL
Java_com_moderncraft_runtime_RuntimeBridge_nativeSetEnv(JNIEnv *env, jclass clazz, jstring key, jstring value) {
    (void) clazz;
    const char *k = (*env)->GetStringUTFChars(env, key, NULL);
    const char *v = (*env)->GetStringUTFChars(env, value, NULL);
    setenv(k, v, 1);
    (*env)->ReleaseStringUTFChars(env, key, k);
    (*env)->ReleaseStringUTFChars(env, value, v);
}

JNIEXPORT jint JNICALL
Java_com_moderncraft_runtime_RuntimeBridge_nativeChdir(JNIEnv *env, jclass clazz, jstring path) {
    (void) clazz;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    int res = chdir(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return res;
}

JNIEXPORT jlong JNICALL
Java_com_moderncraft_runtime_RuntimeBridge_nativeDlopen(JNIEnv *env, jclass clazz, jstring name) {
    (void) clazz;
    dlerror();
    const char *lib = (*env)->GetStringUTFChars(env, name, NULL);
    void *handle = dlopen(lib, RTLD_GLOBAL | RTLD_LAZY);
    if (handle == NULL) {
        const char *err = dlerror();
        MCL_LOG("dlopen(%s) failed: %s", lib, err ? err : "unknown");
    }
    (*env)->ReleaseStringUTFChars(env, name, lib);
    return (jlong) (uintptr_t) handle;
}

JNIEXPORT void JNICALL
Java_com_moderncraft_runtime_RuntimeBridge_nativeSetLdLibraryPath(JNIEnv *env, jclass clazz, jstring path) {
    (void) clazz;
    void *libdl = dlopen("libdl.so", RTLD_LAZY);
    if (libdl == NULL) return;
    void *sym = dlsym(libdl, "android_update_LD_LIBRARY_PATH");
    if (sym == NULL) {
        sym = dlsym(libdl, "__loader_android_update_LD_LIBRARY_PATH");
    }
    if (sym == NULL) {
        MCL_ERR("android_update_LD_LIBRARY_PATH not found");
        return;
    }
    android_update_LD_LIBRARY_PATH_t updateFn = (android_update_LD_LIBRARY_PATH_t) sym;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    updateFn(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
}

JNIEXPORT void JNICALL
Java_com_moderncraft_runtime_RuntimeBridge_nativeSetupExitTrap(JNIEnv *env, jobject thiz) {
    JavaVM *jvm = NULL;
    (*env)->GetJavaVM(env, &jvm);
    jclass cls = (*env)->GetObjectClass(env, thiz);
    jmethodID method = (*env)->GetMethodID(env, cls, "onNativeExit", "(I)V");
    (*env)->DeleteLocalRef(env, cls);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        method = NULL;
    }

    jobject newBridge = (*env)->NewGlobalRef(env, thiz);
    atomic_store(&s_exit_jvm, jvm);
    atomic_store(&s_exit_method, method);
    jobject oldBridge = atomic_exchange(&s_exit_bridge, newBridge);
    if (oldBridge != NULL) {
        (*env)->DeleteGlobalRef(env, oldBridge);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_moderncraft_runtime_RuntimeBridge_nativePrepareVulkanLoader(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    return mcl_load_vulkan_loader() != NULL ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_moderncraft_runtime_RuntimeBridge_nativeSetTextInputActive(JNIEnv *env, jclass clazz, jboolean active) {
    (void) env;
    (void) clazz;
    return mcl_sdl_set_text_input_active(active == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}
