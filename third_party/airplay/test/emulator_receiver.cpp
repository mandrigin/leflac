// SPDX-License-Identifier: Apache-2.0
// LE FLAC emulator fixture. Reuse upstream's simulated receiver on real
// loopback sockets so the Android app exercises the JNI and poll host too.
#define main runCoreTests
#include "core_tests.cpp"
#undef main

#include <arpa/inet.h>
#include <poll.h>
#include <unistd.h>
#include <csignal>

static int endpoint(int type, uint16_t port) {
    const int fd = socket(AF_INET, type, 0);
    int reuse = 1;
    setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &reuse, sizeof(reuse));
    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
    addr.sin_port = htons(port);
    if (bind(fd, reinterpret_cast<sockaddr*>(&addr), sizeof(addr)) ||
        (type == SOCK_STREAM && listen(fd, 1))) {
        perror("fixture socket");
        std::exit(1);
    }
    return fd;
}

int main() {
    alarm(90);
    signal(SIGPIPE, SIG_IGN);
    FakeReceiver rx;
    rx.mode = FakeReceiver::Mode::Ap2Transient;
    rx.eventPort = 17421;
    rx.dataPort = 17422;
    int control = endpoint(SOCK_STREAM, 17420);
    int events = endpoint(SOCK_STREAM, rx.eventPort);
    int audio = endpoint(SOCK_DGRAM, rx.dataPort);
    int client = accept(control, nullptr, nullptr);
    pollfd fds[] = {{client, POLLIN, 0}, {events, POLLIN, 0}, {audio, POLLIN, 0}};
    int packets = 0, signalPackets = 0, replies = 0, invalid = 0, silentAfterSeek = 0;
    int silenceStart = -1;
    auto start = Clock::now();
    while (Clock::now() - start < std::chrono::seconds(36) && poll(fds, 3, 3000) > 0) {
        char buf[8192];
        if (fds[0].revents) {
            auto n = read(client, buf, sizeof(buf));
            if (n <= 0) break;
            auto reply = rx.onControlBytes({buf, size_t(n)});
            if (!reply.empty()) send(client, reply.data(), reply.size(), 0);
        }
        if (fds[1].revents) {
            if (fds[1].fd == events) {
                fds[1].fd = accept(events, nullptr, nullptr);
            } else {
                auto n = read(fds[1].fd, buf, sizeof(buf));
                if (n <= 0) break;
                auto reply = rx.readEventReplies({buf, size_t(n)});
                if (reply.find("200 OK") != std::string::npos) ++replies;
            }
        }
        if (fds[2].revents) {
            auto n = read(audio, buf, sizeof(buf));
            if (n <= 0) break;
            auto pcm = rx.decodeAudio(std::string(buf, size_t(n)));
            if (!pcm) ++invalid;
            else if (std::any_of(pcm->begin(), pcm->end(), [](int16_t x){return x != 0;})) {
                ++signalPackets;
                if (silenceStart >= 0) {
                    printf("Silence at packet %d for %d packets\n", silenceStart, packets - silenceStart);
                    silenceStart = -1;
                }
            } else if (packets > 1000) {
                if (silenceStart < 0) silenceStart = packets;
                ++silentAfterSeek;
            }
            if (++packets % 500 == 0) {
                auto event = rx.pushEvent("POST /command RTSP/1.0\r\nCSeq: 1\r\nContent-Length: 0\r\n\r\n");
                send(fds[1].fd, event.data(), event.size(), 0);
            }
        }
    }
    printf("%d packets, %d with signal, %d invalid, %d event replies\n",
           packets, signalPackets, invalid, replies);
    printf("%d silent packets across track boundaries after seek\n", silentAfterSeek);
    // Both Android fixtures change volume after launch, then restore 25%.
    const auto* level = rx.last("SET_PARAMETER");
    const bool controls = rx.count("SET_PARAMETER") >= 3 && level &&
        level->body == "volume: -22.500000";
    printf("%d volume updates, returned to 25%%: %s\n", rx.count("SET_PARAMETER"), controls ? "yes" : "no");
    return controls && silentAfterSeek == 0 && packets > 3900 && signalPackets > 3400 && invalid == 0 && replies >= 7 ? 0 : 1;
}
