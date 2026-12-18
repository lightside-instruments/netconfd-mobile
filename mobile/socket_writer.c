// The 2.15 streaming writer reuses each buffer immediately after send_buff.
// Wait for the local SSH bridge to drain a full socket before reusing it.
#include <errno.h>
#include <poll.h>
#include <sys/socket.h>
#include <unistd.h>
#include "procdefs.h"
#include "send_buff.h"
#include "yuma123_mobile.h"

status_t send_buff(int fd, const char *buffer, size_t count) {
    struct pollfd socket = { .fd = fd, .events = POLLOUT };
    int waits = 0;
    while (count) {
        ssize_t sent = write(fd, buffer, count);
        if (sent > 0) {
            buffer += sent;
            count -= (size_t)sent;
            waits = 0;
            continue;
        }
        if (sent == 0) break;
        if (errno == EINTR) continue;
        if (errno != EAGAIN && errno != EWOULDBLOCK) break;

        // Bound a stalled bridge to five seconds and keep Stop responsive.
        if (ym_status() == YM_STOPPING || ++waits > 50) break;
        int ready = poll(&socket, 1, 100);
        if (ready < 0 && errno != EINTR) break;
        if (ready > 0 && (socket.revents & (POLLERR | POLLHUP | POLLNVAL))) break;
    }
    if (!count) return NO_ERR;

    // Do not append more XML to an incomplete reply.
    shutdown(fd, SHUT_RDWR);
    return ERR_NCX_OPERATION_FAILED;
}
