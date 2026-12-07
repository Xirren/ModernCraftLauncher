#include "native_hooks.h"
#include "log.h"

#include <errno.h>
#include <sys/stat.h>

typedef int (*chmod_func_t)(const char *, mode_t);
typedef int (*fchmod_func_t)(int, mode_t);

static int custom_chmod(const char *filename, mode_t mode) {
    int result = BYTEHOOK_CALL_PREV(custom_chmod, chmod_func_t, filename, mode);
    if (result != 0) errno = 0;
    BYTEHOOK_POP_STACK();
    return 0;
}

static int custom_fchmod(int fd, mode_t mode) {
    int result = BYTEHOOK_CALL_PREV(custom_fchmod, fchmod_func_t, fd, mode);
    if (result != 0) errno = 0;
    BYTEHOOK_POP_STACK();
    return 0;
}

void create_chmod_hooks(bytehook_hook_all_t hook_all) {
    hook_all(NULL, "chmod", (void *) &custom_chmod, NULL, NULL);
    hook_all(NULL, "fchmod", (void *) &custom_fchmod, NULL, NULL);
    MCL_LOG("chmod hooks installed");
}
