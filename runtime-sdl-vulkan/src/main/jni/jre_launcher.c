#include "mcl_env.h"
#include "log.h"

#include <dlfcn.h>
#include <errno.h>
#include <jni.h>
#include <pthread.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define FULL_VERSION "25.0.0-internal"
#define DOT_VERSION "25.0"

typedef jint JLI_Launch_func(
        int argc, char **argv,
        int jargc, const char **jargv,
        int appclassc, const char **appclassv,
        const char *fullversion,
        const char *dotversion,
        const char *pname,
        const char *lname,
        jboolean javaargs,
        jboolean cpwildcard,
        jboolean javaw,
        jint ergo
);

static struct {
    sigset_t tracked_sigset;
    int pipe[2];
} s_abort_waiter;

_Noreturn static void *abort_waiter_thread(void *arg) {
    (void) arg;
    pthread_sigmask(SIG_BLOCK, &s_abort_waiter.tracked_sigset, NULL);
    int sig = SIGABRT;
    ssize_t n;
    do {
        n = read(s_abort_waiter.pipe[0], &sig, sizeof(int));
    } while (n < 0 && errno == EINTR);
    if (n == (ssize_t) sizeof(int)) {
        mcl_nominal_exit(sig);
    }
    mcl_nominal_exit(SIGABRT);
}

_Noreturn static void abort_waiter_handler(int sig) {
    (void) write(s_abort_waiter.pipe[1], &sig, sizeof(int));
    for (;;) {
        pause();
    }
}

static void abort_waiter_setup(void) {
    sigemptyset(&s_abort_waiter.tracked_sigset);
    sigaddset(&s_abort_waiter.tracked_sigset, SIGABRT);

    if (pipe(s_abort_waiter.pipe) != 0) {
        MCL_ERR("Failed to set up abort pipe: %s", strerror(errno));
        return;
    }

    pthread_t tid;
    if (pthread_create(&tid, NULL, abort_waiter_thread, NULL) != 0) {
        close(s_abort_waiter.pipe[0]);
        close(s_abort_waiter.pipe[1]);
        return;
    }
    pthread_detach(tid);

    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = abort_waiter_handler;
    sigaction(SIGABRT, &sa, NULL);
}

static jint launch_jvm_internal(int argc, char **argv) {
    void *libjli = dlopen("libjli.so", RTLD_LAZY | RTLD_GLOBAL);
    if (libjli == NULL) {
        MCL_ERR("libjli.so dlopen failed: %s", dlerror());
        return -1;
    }

    struct sigaction clean_sa;
    memset(&clean_sa, 0, sizeof(clean_sa));
    for (int sigid = SIGHUP; sigid < NSIG; sigid++) {
        // Never touch uncatchable signals, ART/bionic internal signals, or real-time signals.
        if (sigid == SIGKILL || sigid == SIGSTOP ||
            sigid == SIGUSR1 || sigid == SIGUSR2 || sigid == SIGSYS
#ifdef SIGRTMIN
            || sigid >= SIGRTMIN
#endif
        ) {
            continue;
        }
        // Keep SIGPIPE ignored (Android default) so broken pipes return EPIPE instead of killing the process.
        // Reset SIGSEGV to SIG_DFL (never SIG_IGN, which is POSIX UB) so HotSpot installs its own handler cleanly.
        clean_sa.sa_handler = (sigid == SIGPIPE) ? SIG_IGN : SIG_DFL;
        sigaction(sigid, &clean_sa, NULL);
    }
    abort_waiter_setup();

    JLI_Launch_func *pJLI_Launch = (JLI_Launch_func *) dlsym(libjli, "JLI_Launch");
    if (pJLI_Launch == NULL) {
        MCL_ERR("JLI_Launch symbol not found");
        return -1;
    }

    MCL_LOG("Calling JLI_Launch with %d args", argc);
    return pJLI_Launch(
            argc, argv,
            0, NULL,
            0, NULL,
            FULL_VERSION,
            DOT_VERSION,
            argv[0],
            argv[0],
            JNI_FALSE,
            JNI_TRUE,
            JNI_FALSE,
            0
    );
}

JNIEXPORT jint JNICALL
Java_com_oracle_dalvik_VMLauncher_launchJVM(JNIEnv *env, jclass clazz, jobjectArray argsArray) {
    (void) clazz;
    if (argsArray == NULL) {
        return -1;
    }

    jsize argc = (*env)->GetArrayLength(env, argsArray);
    if (argc <= 0) {
        MCL_ERR("launchJVM called with empty argsArray");
        return -1;
    }

    char **argv = (char **) calloc((size_t) argc + 1, sizeof(char *));
    if (argv == NULL) return -1;

    for (jsize i = 0; i < argc; i++) {
        jstring s = (jstring) (*env)->GetObjectArrayElement(env, argsArray, i);
        if (s == NULL) {
            MCL_ERR("launchJVM arg[%d] is NULL", (int) i);
            for (jsize j = 0; j < i; j++) free(argv[j]);
            free(argv);
            return -1;
        }
        const char *utf = (*env)->GetStringUTFChars(env, s, NULL);
        if (utf == NULL) {
            (*env)->DeleteLocalRef(env, s);
            for (jsize j = 0; j < i; j++) free(argv[j]);
            free(argv);
            return -1;
        }
        argv[i] = strdup(utf);
        (*env)->ReleaseStringUTFChars(env, s, utf);
        (*env)->DeleteLocalRef(env, s);
        if (argv[i] == NULL) {
            for (jsize j = 0; j < i; j++) free(argv[j]);
            free(argv);
            return -1;
        }
    }
    argv[argc] = NULL;

    jint res = launch_jvm_internal((int) argc, argv);

    for (jsize i = 0; i < argc; i++) {
        free(argv[i]);
    }
    free(argv);
    return res;
}
