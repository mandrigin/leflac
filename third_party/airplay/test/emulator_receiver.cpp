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
#include <cmath>
#include <thread>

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

// --group starts two independent AirPlay peers. Use the advertised playout
// times to exclude arrival jitter on the emulator's UDP bridge.
struct Room {
    int port;
    bool slow;
    bool disconnected = false;
    Clock::time_point end;
    std::vector<int16_t> samples;
    std::vector<double> playout;
    std::vector<std::string> volumes;
    std::vector<std::string> syncs;
    uint32_t syncRtp = 0, nextRtp = 0, firstRtp = 0;
    double syncNtp = 0;

    bool sync(const std::string& packet) {
        if (packet.size() != 20 || uint8_t(packet[1]) != 0xD4 || !be32(packet, 8) ||
            uint8_t(packet[0]) != (syncs.empty() ? 0x90 : 0x80) ||
            be32(packet, 16) - be32(packet, 4) != 66150) return false;
        syncs.push_back(packet);
        syncRtp = be32(packet, 4);
        syncNtp = be32(packet, 8) + std::ldexp(double(be32(packet, 12)), -32);
        return true;
    }

    bool audio(uint32_t rtp, const std::vector<int16_t>& pcm) {
        if (playout.empty()) firstRtp = rtp;
        else if (rtp != nextRtp) return false;
        nextRtp = rtp + 352;
        samples.insert(samples.end(), pcm.begin(), pcm.end());
        playout.push_back(syncNtp + int32_t(rtp - syncRtp) / 44100.0);
        return !syncs.empty();
    }
};

static bool receive(Room* room = nullptr, bool decline = false) {
    const int port = room ? room->port : 17420;
    FakeReceiver rx;
    rx.mode = FakeReceiver::Mode::Ap2Transient;
    rx.eventPort = port + 1;
    rx.dataPort = port + 2;
    rx.ap2ControlPort = port + 3;
    int control = endpoint(SOCK_STREAM, port);
    int events = endpoint(SOCK_STREAM, rx.eventPort);
    int audio = endpoint(SOCK_DGRAM, rx.dataPort);
    int sync = room ? endpoint(SOCK_DGRAM, rx.ap2ControlPort) : -1;
    int client = accept(control, nullptr, nullptr);
    if (room && room->slow) std::this_thread::sleep_for(std::chrono::milliseconds(700));
    pollfd fds[] = {{client, POLLIN, 0}, {events, POLLIN, 0}, {audio, POLLIN, 0}, {sync, POLLIN, 0}};
    int packets = 0, signalPackets = 0, replies = 0, invalid = 0, silentAfterSeek = 0;
    int silenceStart = -1;
    auto start = Clock::now();
    while (!(decline && room->slow) &&
           Clock::now() - start < std::chrono::seconds(36) && poll(fds, 4, 3000) > 0) {
        char buf[8192];
        if (fds[0].revents) {
            auto n = read(client, buf, sizeof(buf));
            if (n <= 0) {
                if (room) room->disconnected = true;
                break;
            }
            auto reply = rx.onControlBytes({buf, size_t(n)});
            if (!reply.empty()) send(client, reply.data(), reply.size(), 0);
        }
        if (fds[1].revents) {
            if (fds[1].fd == events) {
                fds[1].fd = accept(events, nullptr, nullptr);
            } else {
                auto n = read(fds[1].fd, buf, sizeof(buf));
                if (n <= 0) {
                    if (room) room->disconnected = true;
                    break;
                }
                auto reply = rx.readEventReplies({buf, size_t(n)});
                if (reply.find("200 OK") != std::string::npos) ++replies;
            }
        }
        if (fds[3].revents) {
            auto n = read(sync, buf, sizeof(buf));
            if (n <= 0 || !room->sync(std::string(buf, size_t(n)))) ++invalid;
        }
        if (fds[2].revents) {
            auto n = read(audio, buf, sizeof(buf));
            if (n <= 0) break;
            std::string packet(buf, size_t(n));
            auto pcm = rx.decodeAudio(packet);
            if (!pcm || (room && !room->audio(be32(packet, 4), *pcm))) ++invalid;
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
            // Drop the second room after 12 s. The first peer must see
            // the transmitter close its connection, not continue alone.
            if (room && room->slow && signalPackets == 1504) break;
        }
    }
    if (room) room->end = Clock::now();
    close(client);
    if (fds[1].fd != events) close(fds[1].fd);
    close(events);
    close(audio);
    close(control);
    if (sync >= 0) close(sync);
    printf("Port %d: %d packets, %d with signal, %d invalid, %d event replies\n",
           port, packets, signalPackets, invalid, replies);
    if (decline) {
        // B refused to pair. A must close without sending even one audio
        // packet or sync despite having accepted RECORD.
        return room->slow || (room->disconnected && rx.last("RECORD") &&
                              packets == 0 && room->syncs.empty() && invalid == 0);
    }
    if (room) {
        for (const auto& request : rx.requests) {
            if (request.method == "SET_PARAMETER") room->volumes.push_back(request.body);
        }
        return !rx.controlDecryptFailed && invalid == 0 && packets == signalPackets &&
               signalPackets >= 1500 && replies >= 2 && room->syncs.size() >= 12;
    }
    printf("%d silent packets across track boundaries after seek\n", silentAfterSeek);
    // Both Android fixtures change volume after launch, then restore 25%.
    const auto* level = rx.last("SET_PARAMETER");
    const bool controls = rx.count("SET_PARAMETER") >= 3 && level &&
        level->body == "volume: -22.500000";
    printf("%d volume updates, returned to 25%%: %s\n", rx.count("SET_PARAMETER"), controls ? "yes" : "no");
    return controls && silentAfterSeek == 0 && packets > 3900 && signalPackets > 3400 && invalid == 0 && replies >= 7;
}

static bool groupTest(bool decline) {
    Room a{17420, false}, b{17430, true};
    bool bOk = false;
    std::thread delayed([&] { bOk = receive(&b, decline); });
    bool aOk = receive(&a, decline);
    delayed.join();
    if (decline) return aOk && bOk;
    const size_t packets = std::min(a.playout.size(), b.playout.size());
    // Require byte-identical sync anchors. UDP may deliver the latest
    // anchor to one peer a packet earlier, so allow <1 sample of rounding
    // when each peer reconstructs its timeline from the last received sync.
    const size_t syncs = std::min(a.syncs.size(), b.syncs.size());
    const bool matched = std::equal(a.syncs.begin(), a.syncs.begin() + syncs, b.syncs.begin());
    double skew = 0;
    for (size_t i = 0; i < packets; ++i)
        skew = std::max(skew, std::abs(a.playout[i] - b.playout[i]));
    const bool same = std::equal(a.samples.begin(), a.samples.begin() + packets * 704, b.samples.begin());
    const auto lag = std::chrono::duration_cast<std::chrono::milliseconds>(a.end - b.end).count();
    printf("%zu stereo frames, identical PCM: %s, %zu matching syncs, max playout skew %.3f ms, disconnect %lld ms\n",
           packets * 352, same ? "yes" : "no", matched ? syncs : 0, skew * 1000, (long long)lag);
    for (const Room* room : {&a, &b}) {
        printf("Port %d", room->port);
        for (auto& v : room->volumes) printf("  %s", v.c_str());
        printf("\n");
    }
    // Check the gain change in the mixer too. Master and room trims
    // affect only SET_PARAMETER, never the common PCM.
    const bool mixed = std::count(a.samples.begin(), a.samples.end(), 3300) > 40'000 &&
                       std::count(a.samples.begin(), a.samples.end(), 3200) > 200'000;
    const std::vector<std::string> levelsA{"volume: -18.000000", "volume: -25.500000"};
    const std::vector<std::string> levelsB{"volume: -24.000000", "volume: -144.000000", "volume: -21.000000"};
    return aOk && bOk && same && mixed && matched && a.firstRtp == b.firstRtp && skew < 1.0 / 44100 &&
           a.disconnected && !b.disconnected && lag >= 0 && lag < 2000 &&
           a.volumes == levelsA && b.volumes == levelsB;
}

int main(int argc, char** argv) {
    alarm(90);
    signal(SIGPIPE, SIG_IGN);
    if (argc == 2 && std::string_view(argv[1]) == "--group") return groupTest(false) ? 0 : 1;
    if (argc == 2 && std::string_view(argv[1]) == "--decline") return groupTest(true) ? 0 : 1;
    return receive() ? 0 : 1;
}
