// SPDX-License-Identifier: GPL-3.0-or-later
#include "Bridge.h"
#include <fcntl.h>
#include <poll.h>

// Use the same stream buffers and Stockfish boot sequence as the Android
// and host bridges. Only the transport endpoints differ.
#define COCOAFISH_NO_JNI
#include "../../app/src/main/cpp/stockfish_jni.cpp"

bool cocoaStart() {
    if (g.started.exchange(true))
        return false;

    int input[2], output[2];
    if (pipe(input) != 0)
        return false;
    if (pipe(output) != 0) {
        close(input[0]);
        close(input[1]);
        return false;
    }

    // A disconnected engine must not send SIGPIPE to the whole application.
    fcntl(input[1], F_SETNOSIGPIPE, 1);
    g.cmdWrite = input[1];
    g.outRead = output[0];
    std::thread(engineMain, input[0], output[1]).detach();
    return true;
}

bool cocoaSend(const char *command) {
    std::string line(command);
    line += '\n';
    size_t offset = 0;
    while (offset < line.size()) {
        ssize_t n = write(g.cmdWrite, line.data() + offset, line.size() - offset);
        if (n < 0 && errno == EINTR)
            continue;
        if (n <= 0)
            return false;
        offset += n;
    }
    return true;
}

const char *cocoaReceive(int timeoutMillis) {
    static std::string line;
    for (;;) {
        size_t nl = g.pending.find('\n');
        if (nl != std::string::npos) {
            line.assign(g.pending, 0, nl);
            g.pending.erase(0, nl + 1);
            return line.c_str();
        }

        pollfd descriptor{g.outRead.load(), POLLIN, 0};
        int status = poll(&descriptor, 1, timeoutMillis);
        if (!status || (status < 0 && errno == EINTR))
            return "";
        if (status < 0)
            return nullptr;
        char buffer[kBufSize];
        ssize_t n = read(descriptor.fd, buffer, sizeof(buffer));
        if (n < 0 && errno == EINTR)
            continue;
        if (n <= 0)
            return nullptr;
        g.pending.append(buffer, static_cast<size_t>(n));
    }
}
