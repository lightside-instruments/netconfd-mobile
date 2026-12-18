#include "yuma123_mobile.h"
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/un.h>
#include <unistd.h>
#include <signal.h>
#include <sys/stat.h>
#include "libymssh.h"
#include "procdefs.h"
#include "agt.h"
#include "agt_acm.h"
#include "camera.h"
#include "agt_ncxserver.h"
#include "ncx.h"
#include "ncxmod.h"

// The SSH login and the embedded agent's superuser must match.
#define YM_USERNAME "netconf"

static atomic_int state;
static char authorized[2048], fingerprint[64];
static int requested, bound, idle_seconds;
int ym_port(void) { return ym_status() == YM_READY ? bound : 0; }
const char *ym_fingerprint(void) { return ym_status() == YM_READY ? fingerprint : ""; }
static char modarg[4096], sockarg[256];
static char home[128];
const char *ym_home(void) { return home; }

// The app owns process signal handlers.
void agt_signal_init(void) {}
void agt_signal_cleanup(void) {}

int ym_status(void) { return atomic_load(&state); }
int ym_stopping(void) { return ym_status() == YM_STOPPING; }
void ym_ready(void) {
    if (bound && !ym_stopping()) ymSSHServe();
    int expected = YM_STARTING;
    atomic_compare_exchange_strong(&state, &expected, YM_READY);
}
void ym_stop(void) {
    ym_camera_enable(0);
    int s = ym_status();
    while (s == YM_STARTING || s == YM_READY) {
        if (atomic_compare_exchange_weak(&state, &s, YM_STOPPING)) break;
    }
}

static int password_length;
static void discard_password(char *password) {
    volatile char *bytes = password;
    for (int i = 0; i < password_length; i++) bytes[i] = 0;
    free(password);
    password_length = 0;
}

static void *run(void *password) {
    sigset_t mask;
    sigemptyset(&mask);
    sigaddset(&mask, SIGPIPE);
    pthread_sigmask(SIG_BLOCK, &mask, NULL);
    char portarg[32], idlearg[32];
    if (requested) {
        bound = ymSSHBind(home, authorized, YM_USERNAME, NCX_SERVER_MAGIC, requested, fingerprint, password, password_length);
        discard_password(password);
        if (bound < 0) {
            atomic_store(&state, bound);
            return NULL;
        }
    }
    snprintf(portarg, sizeof portarg, "--port=%d", bound ? bound : 830);
    snprintf(idlearg, sizeof idlearg, "--idle-timeout=%d", idle_seconds);
    char *args[] = {"netconfd", modarg, sockarg, "--no-startup", portarg, idlearg,
                    "--superuser=" YM_USERNAME, NULL};
    const int argc = sizeof args / sizeof args[0] - 1;
    boolean version = FALSE;
    help_mode_t help = HELP_MODE_NONE;
    status_t r = ncx_init(FALSE, LOG_DEBUG_INFO, TRUE, "yuma123 Mobile", argc, args);
    if (!r) r = ncxmod_load_module(NCXMOD_YUMA_NETCONF, NULL, NULL, NULL);
    if (!r) r = ncxmod_load_module(NCXMOD_NETCONFD_EX, NULL, NULL, NULL);
    if (!r) {
        r = agt_init1(argc, args, &version, &help);
        if (!r) r = ncxmod_load_module(NCXMOD_WITH_DEFAULTS, NULL,
                                      &agt_get_profile()->agt_savedevQ, NULL);
        ncx_module_t *camera = NULL;
        if (!r) r = ncxmod_load_module((const xmlChar *)"lsi-camera", NULL,
                                        &agt_get_profile()->agt_savedevQ, &camera);
        if (!r) r = ncxmod_load_module((const xmlChar *)"lsi-camera-settings", NULL,
                                        &agt_get_profile()->agt_savedevQ, NULL);
        if (!r) r = agt_init2();
        if (!r) r = ym_camera_init(camera);
        if (!r) {
            ses_cb_t login = { .username = (xmlChar *)YM_USERNAME };
            if (!agt_acm_session_is_superuser(&login)) r = ERR_NCX_ACCESS_DENIED;
        }
        if (!r && !ym_stopping()) r = agt_ncxserver_run();
        agt_cleanup();
    }
    ym_camera_enable(0);
    if (bound) ymSSHStop();
    ncx_cleanup();
    atomic_store(&state, -(int)r);
    return NULL;
}

int ym_start(const char *modules, const char *path) {
    return ym_start_ssh(modules, path, NULL, 0);
}

int ym_start_ssh(const char *modules, const char *path, const char *key, int port) {
    return ym_start_auth(modules, path, key, port, NULL, 0);
}

int ym_start_auth(const char *modules, const char *path, const char *key, int port,
                  const char *password, int length) {
    return ym_start_configured(modules, path, key, port, password, length, 3600);
}

int ym_start_configured(const char *modules, const char *path, const char *key, int port,
                        const char *password, int length, int idle) {
    int s = ym_status();
    if (s > 0 || !atomic_compare_exchange_strong(&state, &s, YM_STARTING)) return -1;
    if (!modules || !path || strlen(path) + 2 >= sizeof(((struct sockaddr_un *)0)->sun_path)
        || snprintf(modarg, sizeof modarg, "--modpath=%s", modules) >= sizeof modarg) {
        atomic_store(&state, -2);
        return -2;
    }
    if (port < 0 || port > 65535 || (port && (!key || strlen(key) >= sizeof authorized))) {
        atomic_store(&state, -4);
        return -4;
    }
    if (idle != 0 && (idle < 10 || idle > 360000)) {
        atomic_store(&state, -9);
        return -9;
    }
    idle_seconds = idle;
    if (length < 0 || (length && (!password || !port)) || (port && !length && !*key)) {
        atomic_store(&state, -8);
        return -8;
    }
    char *copy = NULL;
    if (length) {
        copy = malloc(length);
        if (!copy) {
            atomic_store(&state, -3);
            return -3;
        }
        memcpy(copy, password, length);
    }
    password_length = length;
    requested = port;
    bound = 0;
    if (port) strcpy(authorized, key);
    strcpy(home, path);
    char socket_file[128];
    snprintf(socket_file, sizeof socket_file, "%s/s", path);
    struct stat st;
    if (!lstat(socket_file, &st) && S_ISSOCK(st.st_mode)) unlink(socket_file);
    snprintf(sockarg, sizeof sockarg, "--ncxserver-sockname=%s", socket_file);
    pthread_t t;
    if (pthread_create(&t, NULL, run, copy)) {
        discard_password(copy);
        atomic_store(&state, -3);
        return -3;
    }
    pthread_detach(t);
    return 0;
}
