#include "yuma_mobile.h"
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <string.h>
#include <sys/un.h>
#include <unistd.h>
#include <signal.h>
#include <sys/stat.h>
#include "procdefs.h"
#include "agt.h"
#include "agt_ncxserver.h"
#include "ncx.h"
#include "ncxmod.h"

static atomic_int state;
static char modarg[4096], sockarg[256];
static char home[128];
const char *ym_home(void) { return home; }

// The app owns process signal handlers.
void agt_signal_init(void) {}
void agt_signal_cleanup(void) {}

int ym_status(void) { return atomic_load(&state); }
int ym_stopping(void) { return ym_status() == YM_STOPPING; }
void ym_ready(void) {
    int expected = YM_STARTING;
    atomic_compare_exchange_strong(&state, &expected, YM_READY);
}
void ym_stop(void) {
    int s = ym_status();
    while (s == YM_STARTING || s == YM_READY) {
        if (atomic_compare_exchange_weak(&state, &s, YM_STOPPING)) break;
    }
}

static void *run(void *unused) {
    sigset_t mask;
    sigemptyset(&mask);
    sigaddset(&mask, SIGPIPE);
    pthread_sigmask(SIG_BLOCK, &mask, NULL);
    char *args[] = {"netconfd", modarg, sockarg, "--no-startup", NULL};
    boolean version = FALSE;
    help_mode_t help = HELP_MODE_NONE;
    status_t r = ncx_init(FALSE, LOG_DEBUG_INFO, TRUE, "Yuma Mobile", 4, args);
    if (!r) r = ncxmod_load_module(NCXMOD_YUMA_NETCONF, NULL, NULL, NULL);
    if (!r) r = ncxmod_load_module(NCXMOD_NETCONFD_EX, NULL, NULL, NULL);
    if (!r) {
        r = agt_init1(4, args, &version, &help);
        if (!r) r = ncxmod_load_module(NCXMOD_WITH_DEFAULTS, NULL,
                                      &agt_get_profile()->agt_savedevQ, NULL);
        if (!r) r = agt_init2();
        if (!r && !ym_stopping()) r = agt_ncxserver_run();
        agt_cleanup();
    }
    ncx_cleanup();
    atomic_store(&state, -(int)r);
    return NULL;
}

int ym_start(const char *modules, const char *path) {
    int s = ym_status();
    if (s > 0 || !atomic_compare_exchange_strong(&state, &s, YM_STARTING)) return -1;
    if (!modules || !path || strlen(path) + 2 >= sizeof(((struct sockaddr_un *)0)->sun_path)
        || snprintf(modarg, sizeof modarg, "--modpath=%s", modules) >= sizeof modarg) {
        atomic_store(&state, -2);
        return -2;
    }
    strcpy(home, path);
    char socket_file[128];
    snprintf(socket_file, sizeof socket_file, "%s/s", path);
    struct stat st;
    if (!lstat(socket_file, &st) && S_ISSOCK(st.st_mode)) unlink(socket_file);
    snprintf(sockarg, sizeof sockarg, "--ncxserver-sockname=%s", socket_file);
    pthread_t t;
    if (pthread_create(&t, NULL, run, NULL)) {
        atomic_store(&state, -3);
        return -3;
    }
    pthread_detach(t);
    return 0;
}
