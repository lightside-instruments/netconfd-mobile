#include "yuma123_mobile.h"
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <unistd.h>
// Deterministic binary fixture only for the host regression executable.
int ym_capture_jpeg(int lens, const ym_camera_settings *settings,
                    int *observed_focus, unsigned char **bytes) {
    static unsigned char serial;
    const int size = 256 * 1024;
    unsigned char *data = calloc(size, 1);
    if (!data) return 0;
    data[0] = 0xff;
    data[1] = 0xd8;
    data[3] = lens;
    data[4] = ++serial;
    snprintf((char *)data + 5, 64, "%d,%d,%d,%d,%dx%d", settings->focus, settings->iso,
             settings->shutter_us, settings->zoom_percent, settings->width, settings->height);
    *observed_focus = settings->focus >= 0 ? settings->focus : serial * 100;
    if (lens == YM_REAR) {
        int mm = settings->focus_mm;
        if (mm >= 0) observed_focus[0] = mm ? 100000 / mm : 0;
        observed_focus[1] = observed_focus[0] ? 100000 / observed_focus[0] : 0;
    }
    const char *revoke = getenv("YM_TEST_REVOKE_AT");
    if (revoke && serial == atoi(revoke)) ym_camera_enable(0);
    data[size-2] = 0xff;
    data[size-1] = 0xd9;
    *bytes = data;
    return size;
}

int main(int argc, char **argv) {
    ym_camera_resolutions(YM_REAR, "640x480 1280x720 1920x1080");
    ym_camera_resolutions(YM_FRONT, "640x480 1280x720");
    ym_camera_focus_range(YM_REAR, YM_APPROXIMATE, 100);
    ym_camera_inventory(YM_REAR | YM_FRONT);
    char modules[4096];
    if (argc < 3 || snprintf(modules, sizeof modules, "%s:%s", argv[1], YM_YANG_DIR) >= sizeof modules) return 1;
    for(int i=0;i<2;i++) {
        char password[256] = {0};
        if (argc == 6) {
            if (strcmp(argv[5], "--password-stdin") || !fgets(password, sizeof password, stdin)) return 1;
            password[strcspn(password, "\n")] = 0;
        }
        int result = argc >= 5
            ? ym_start_auth(modules, argv[2], argv[3], atoi(argv[4]), password, strlen(password))
            : ym_start(modules, argv[2]);
        memset(password, 0, sizeof password);
        if (result) return 1;
        while (ym_status()==YM_STARTING) usleep(10000);
        if (getenv("YM_TEST_CAMERA") && i == 0) ym_camera_enable(YM_REAR | YM_FRONT);
        printf("status %d\n",ym_status()); fflush(stdout);
        if(ym_status()!=YM_READY) return 2;
        if(argc >= 5) { printf("port %d %s\n",ym_port(),ym_fingerprint()); fflush(stdout); }
        getchar();
        ym_stop();
        while (ym_status()==YM_STOPPING) usleep(10000);
        if(ym_status()) return 3;
    }
}
