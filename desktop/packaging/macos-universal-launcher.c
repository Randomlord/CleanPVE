#include <errno.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#if defined(__APPLE__)
#include <mach-o/dyld.h>
#else
#error "The CleanPVE universal launcher is macOS-only"
#endif

static int launcher_path(char *out, size_t out_size) {
    char raw[PATH_MAX];
    uint32_t size = sizeof(raw);
    if (_NSGetExecutablePath(raw, &size) != 0) {
        return -1;
    }
    if (realpath(raw, out) != NULL) {
        return 0;
    }
    if (strlen(raw) + 1 > out_size) {
        return -1;
    }
    memcpy(out, raw, strlen(raw) + 1);
    return 0;
}

int main(int argc, char **argv) {
    char self[PATH_MAX];
    char target[PATH_MAX];
    char resolved[PATH_MAX];
    char *slash;
    const char *arch_dir;
    int written;

    (void)argc;

    if (launcher_path(self, sizeof(self)) != 0) {
        fprintf(stderr, "CleanPVE: cannot resolve launcher path\n");
        return 1;
    }

    slash = strrchr(self, '/');
    if (slash == NULL) {
        fprintf(stderr, "CleanPVE: launcher path is not absolute\n");
        return 1;
    }
    *slash = '\0';

#if defined(__arm64__)
    arch_dir = "arm64";
#else
    arch_dir = "x64";
#endif

    written = snprintf(
        target,
        sizeof(target),
        "%s/../Apps/%s/CleanPVE.app/Contents/MacOS/CleanPVE",
        self,
        arch_dir
    );
    if (written < 0 || (size_t)written >= sizeof(target)) {
        fprintf(stderr, "CleanPVE: nested runtime path is too long\n");
        return 1;
    }

    if (realpath(target, resolved) == NULL) {
        fprintf(stderr, "CleanPVE: missing %s runtime at %s (%s)\n", arch_dir, target, strerror(errno));
        return 1;
    }

    argv[0] = resolved;
    execv(resolved, argv);
    fprintf(stderr, "CleanPVE: execv %s failed: %s\n", resolved, strerror(errno));
    return 1;
}
