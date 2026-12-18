#include "yuma123_mobile.h"
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <unistd.h>
int main(int argc, char **argv) {
    for(int i=0;i<2;i++) {
        char password[256] = {0};
        if (argc == 6) {
            if (strcmp(argv[5], "--password-stdin") || !fgets(password, sizeof password, stdin)) return 1;
            password[strcspn(password, "\n")] = 0;
        }
        int result = argc >= 5
            ? ym_start_auth(argv[1], argv[2], argv[3], atoi(argv[4]), password, strlen(password))
            : ym_start(argv[1], argv[2]);
        memset(password, 0, sizeof password);
        if (result) return 1;
        while (ym_status()==YM_STARTING) usleep(10000);
        printf("status %d\n",ym_status()); fflush(stdout);
        if(ym_status()!=YM_READY) return 2;
        if(argc >= 5) { printf("port %d %s\n",ym_port(),ym_fingerprint()); fflush(stdout); }
        getchar();
        ym_stop();
        while (ym_status()==YM_STOPPING) usleep(10000);
        if(ym_status()) return 3;
    }
}
