#include "yuma123_mobile.h"
#include <arpa/inet.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <stdio.h>
#include <stdlib.h>

// The SSH listener binds INADDR_ANY. Include every up IPv4 address, with
// phone-local loopback addresses last so LAN addresses are easy to find.
char *ym_ipv4_interfaces(void) {
    struct ifaddrs *interfaces = NULL;
    if (getifaddrs(&interfaces) != 0) return NULL;

    size_t count = 0;
    for (struct ifaddrs *it = interfaces; it; it = it->ifa_next) count++;
    const size_t row_size = IF_NAMESIZE + INET_ADDRSTRLEN + 24;
    char *result = calloc(count + 1, row_size);
    if (result) {
        size_t used = 0;
        for (int local = 0; local <= 1; local++) {
            for (struct ifaddrs *it = interfaces; it; it = it->ifa_next) {
                if (!it->ifa_addr || !it->ifa_name || it->ifa_addr->sa_family != AF_INET ||
                    !(it->ifa_flags & IFF_UP) || !!(it->ifa_flags & IFF_LOOPBACK) != local) continue;
                const struct sockaddr_in *addr = (const struct sockaddr_in *)it->ifa_addr;
                char ip[INET_ADDRSTRLEN];
                if (addr->sin_addr.s_addr == INADDR_ANY ||
                    !inet_ntop(AF_INET, &addr->sin_addr, ip, sizeof ip)) continue;
                int n = snprintf(result + used, row_size, "%s%.*s  %s%s",
                                 used ? "\n" : "", IF_NAMESIZE, it->ifa_name, ip,
                                 local ? " (this phone only)" : "");
                if (n > 0 && (size_t)n < row_size) used += n;
            }
        }
    }
    freeifaddrs(interfaces);
    return result;
}
