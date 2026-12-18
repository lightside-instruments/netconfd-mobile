#include "yuma123_mobile.h"
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
int main(int argc, char **argv) {
    for(int i=0;i<2;i++) {
        if(argc == 5 ? ym_start_ssh(argv[1],argv[2],argv[3],atoi(argv[4])) : ym_start(argv[1], argv[2])) return 1;
        while (ym_status()==YM_STARTING) usleep(10000);
        printf("status %d\n",ym_status()); fflush(stdout);
        if(ym_status()!=YM_READY) return 2;
        if(argc == 5) { printf("port %d %s\n",ym_port(),ym_fingerprint()); fflush(stdout); }
        getchar();
        ym_stop();
        while (ym_status()==YM_STOPPING) usleep(10000);
        if(ym_status()) return 3;
    }
}
