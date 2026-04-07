#include <jni.h>
#include <string>
#include <cstdio>
#include <assert.h>
#include <ifaddrs.h>
#include <arpa/inet.h>

extern "C" {
    #include "server.h"
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_lsi_netconfd_MainActivity_stringFromJNI(
        JNIEnv* env,
        jobject /* this */) {
    char buffer[4096];
    char address_str[1024];

    int fd;
    int res;
    fd= server();
    sprintf(buffer, "Listening on socket fd=%d ...\n", fd);

    struct ifaddrs *ifap, *ifa;
    struct sockaddr_in *sa;
    const char *addr;

    getifaddrs (&ifap);
    for (ifa = ifap; ifa; ifa = ifa->ifa_next) {
        if (ifa->ifa_addr && ifa->ifa_addr->sa_family==AF_INET) {
            sa = (struct sockaddr_in *) ifa->ifa_addr;
            addr = inet_ntop(sa->sin_family, (void*)&sa->sin_addr, address_str, 1024);
            sprintf(buffer+strlen(buffer), "Interface: %s\tAddress: %s\n", ifa->ifa_name, addr);
        }
    }

    freeifaddrs(ifap);

    //assert(res==0);
    std::string hello = buffer;
    return env->NewStringUTF(hello.c_str());
}