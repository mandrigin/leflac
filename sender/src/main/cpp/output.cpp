// SPDX-License-Identifier: Apache-2.0
#include <jni.h>
#include "raop_loop.h"
#include "raop_sender.h"
#include "ring_buffer.h"

#include <atomic>
#include <deque>
#include <mutex>

namespace {
using namespace fxchain;
using namespace std::chrono_literals;
using Clock = RaopSender::Clock;

#ifdef LF_TX
constexpr int kRingSeconds = 1; // real-time capture, 80–240 ms pre-roll
constexpr auto kSenderName = "LF-1 TX";
#else
constexpr int kRingSeconds = 8; // Media3 can decode ahead
constexpr auto kSenderName = "LE FLAC";
#endif

// One stream per Media3 output. The network thread can finish an in-flight
// packet safely after a seek because it retains its own reference.
struct Stream {
    // Stereo samples. Keep a bounded allocation, independently limit how
    // much the renderer queues so changing the reserve never discards PCM.
    explicit Stream(int hz, int seconds) : rate(hz), ring(size_t(hz) * 2 * kRingSeconds), reserve(seconds) {}
    const int rate;
    RingBuffer<int16_t> ring;
    std::atomic<int> reserve;
    std::atomic<bool> ended{false};
    std::atomic<bool> playing{false};
    std::atomic<uint64_t> audible{0};
    // Producer only
    uint64_t written = 0;
    // Pump only
    std::deque<std::pair<Clock::time_point, uint64_t>> pending;
    uint64_t sent = 0;
    void tick(uint64_t frames) {
        const auto now = Clock::now();
        if (frames > sent) {
            sent = frames;
            // Match the sender's 66150-frame RTP/NTP offset. Silence used
            // for keep-alive never advances the media clock.
            pending.emplace_back(now + 1500ms, sent);
        }
        while (!pending.empty() && pending.front().first <= now) {
            audible = pending.front().second;
            pending.pop_front();
        }
    }
};
using Ref = std::shared_ptr<Stream>;

struct Session {
    std::mutex lock;
    Ref requested;
    int reserve = std::min(4, kRingSeconds);
    std::atomic<int> volume{-1};
    uint64_t starved = 0;

    // Only the worker touches the sender or sockets. 0 connecting, 1 live,
    // negative values terminal. No receiver-supplied text crosses JNI.
    RaopLoop loop;
    int state = 0;
    Ref current;
    RaopSender sender;
    Session() : sender(loop, events()) {}
    RaopEvents events() {
        RaopEvents e;
        e.launched = [this](bool ok, const auto&) { state = ok ? 1 : -1; };
        e.closed = [this] { if (state >= 0) state = -1; };
        e.pinRequired = [this](const auto&) { state = -2; };
        return e;
    }
    void prepare() {
        const int level = volume.exchange(-1);
        if (level >= 0) sender.setVolume(level);
        Ref next;
        {
            std::lock_guard guard(lock);
            next = requested;
        }
        if (next != current) {
            sender.attachRing(nullptr);
            sender.resetInput();
            current = next;
            if (current) sender.setInputFormat(current->rate);
        }
        sender.attachRing(current && current->playing ? &current->ring : nullptr);
    }
    void pump() {
        prepare();
        const auto before = sender.shortPackets();
        loop.pump(sender, 20ms);
        if (current) {
            // Ignore initial priming, intentional pauses and end-of-item drain.
            if (current->sent && current->playing && !current->ended)
                starved += sender.shortPackets() - before;
            current->tick(sender.consumedFrames());
        }
    }
};

Session& session(jlong ptr) { return *reinterpret_cast<Session*>(ptr); }
Ref& stream(jlong ptr) { return *reinterpret_cast<Ref*>(ptr); }
}


extern "C" JNIEXPORT jlong JNICALL
Java_app_nogarbo_leflac_NativeAirplay_open(JNIEnv* env, jobject, jstring host, jint port) {
    try {
        auto s = std::make_unique<Session>();
        const char* ip = env->GetStringUTFChars(host, nullptr);
        if (!ip) return 0;
        std::string address(ip);
        env->ReleaseStringUTFChars(host, ip);
        RaopIdentity identity;
        identity.name = kSenderName;
        s->sender.setIdentity(identity);
        s->sender.setStrictReceiverAuth(true);
        s->sender.setAuth(RaopDeviceInfo::Auth::HapTransient, true, address, {}, {});
        s->sender.start(address, port, "AirPlay");
        // start() resets pending volume. Override the sender's 0 dB default.
        s->sender.setVolume(25);
        return reinterpret_cast<jlong>(s.release());
    } catch (...) { return 0; }
}

extern "C" JNIEXPORT jint JNICALL
Java_app_nogarbo_leflac_NativeAirplay_pump(JNIEnv*, jobject, jlong ptr) {
    try {
        auto& s = session(ptr);
        if (s.state >= 0) s.pump();
        return s.state;
    } catch (...) { return -1; }
}

#ifdef LF_TX
// Connect all rooms in parallel without serial per-socket sleeps. The first
// loop waits up to one packet; poll all others without blocking. No JNI
// pointer is retained beyond this call. A failure aborts the whole group.
extern "C" JNIEXPORT jint JNICALL
Java_app_nogarbo_leflac_NativeAirplay_pumpRooms(JNIEnv* env, jobject, jlongArray handles) {
    constexpr int maxRooms = 4;
    const int count = env->GetArrayLength(handles);
    if (count < 2 || count > maxRooms) return -1;
    jlong ids[maxRooms];
    env->GetLongArrayRegion(handles, 0, count, ids);
    if (env->ExceptionCheck()) return -1;
    try {
        RaopSender* rooms[maxRooms];
        bool ready = true;
        for (int i = 0; i < count; ++i) {
            if (!ids[i]) return -1;
            auto& s = session(ids[i]);
            rooms[i] = &s.sender;
            s.sender.useSharedClock();
            s.prepare();
            if (s.state >= 0) s.loop.pump(s.sender, i == 0 ? 8ms : 0ms);
            if (s.state < 0) return (s.state == -2 ? -101 : -1) - i;
            if (s.state != 1) ready = false;
        }
        if (!ready) return 0;
        const auto& current = session(ids[0]).current;
        if (current && current->playing &&
            !RaopSender::pumpGroup({rooms, static_cast<size_t>(count)})) return -1;
        return 1;
    } catch (...) { return -1; }
}
#endif

extern "C" JNIEXPORT void JNICALL
Java_app_nogarbo_leflac_NativeAirplay_close(JNIEnv*, jobject, jlong ptr) {
    delete &session(ptr);
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_nogarbo_leflac_NativeAirplay_attach(JNIEnv*, jobject, jlong ptr, jint rate) {
    auto& s = session(ptr);
    std::lock_guard guard(s.lock);
    auto ref = std::make_shared<Stream>(rate, s.reserve);
    s.requested = ref;
    return reinterpret_cast<jlong>(new Ref(ref));
}

extern "C" JNIEXPORT void JNICALL
Java_app_nogarbo_leflac_NativeAirplay_release(JNIEnv*, jobject, jlong ptr) {
    stream(ptr)->playing = false;
    delete &stream(ptr);
}

extern "C" JNIEXPORT void JNICALL
Java_app_nogarbo_leflac_NativeAirplay_play(JNIEnv*, jobject, jlong ptr, jboolean play) {
    stream(ptr)->playing = play;
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_nogarbo_leflac_NativeAirplay_position(JNIEnv*, jobject, jlong ptr) {
    auto& out = *stream(ptr);
    // Round up so Media3's conversion back to frames can finish the last sample.
    return (std::min(out.written, out.audible.load()) * 1000000 + out.rate - 1) / out.rate;
}

extern "C" JNIEXPORT jint JNICALL
Java_app_nogarbo_leflac_NativeAirplay_write(JNIEnv* env, jobject, jlong ptr, jobject buffer,
                                            jint offset, jint bytes, jint channels, jfloat gain) {
    auto& out = *stream(ptr);
    auto* data = static_cast<uint8_t*>(env->GetDirectBufferAddress(buffer));
    if (!data || channels < 1 || channels > 8 || offset < 0 || bytes < 0 ||
        jlong(offset) + bytes > env->GetDirectBufferCapacity(buffer)) return -1;
    const auto* pcm = reinterpret_cast<const int16_t*>(data + offset);
    // Leave a frame for the linear resampler's final right neighbour.
    const size_t limit = size_t(out.rate) * std::min(out.reserve.load(), kRingSeconds);
    const size_t used = out.ring.availableRead() / 2;
    const size_t room = limit - std::min(limit, used);
    if (room <= 1) return 0;
    size_t frames = std::min(size_t(bytes / (channels * 2)), room - 1);
    if (!frames) return 0;
    if (channels == 2 && gain == 1.0f) {
        out.ring.tryPush({pcm, frames * 2});
    } else {
        int16_t stereo[2048];
        frames = std::min(frames, size_t(1024));
        for (size_t i = 0; i < frames; ++i) {
            const auto* frame = pcm + i * channels;
            float left = frame[0], right = frame[channels > 1 ? 1 : 0];
            // Fold extra channels into both sides with headroom. Preserve
            // mono exactly on both channels and leave stereo at unity.
            if (channels > 2) {
                float extra = 0;
                for (int c = 2; c < channels; ++c) extra += frame[c];
                extra /= channels - 2;
                left = (left + extra) * 0.5f;
                right = (right + extra) * 0.5f;
            }
            stereo[2*i] = int16_t(left * gain);
            stereo[2*i+1] = int16_t(right * gain);
        }
        out.ring.tryPush({stereo, frames * 2});
    }
    out.written += frames;
    return jint(frames * channels * 2);
}

extern "C" JNIEXPORT void JNICALL
Java_app_nogarbo_leflac_NativeAirplay_end(JNIEnv*, jobject, jlong ptr) {
    auto& out = *stream(ptr);
    out.ended = true;
    if (out.rate != 44100) {
        constexpr int16_t pad[] = {0, 0};
        out.ring.tryPush(pad);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_app_nogarbo_leflac_NativeAirplay_control(JNIEnv*, jobject, jlong ptr, jint seconds, jint volume) {
    auto& s = session(ptr);
    if (volume >= 0 && volume <= 100) s.volume = volume;
    if (seconds == 1 || seconds == 2 || seconds == 4 || seconds == 8) {
        std::lock_guard guard(s.lock);
        s.reserve = seconds;
        if (s.requested) s.requested->reserve = seconds;
    }
}

// Only called from the same worker as pump(). Counters stay on this device.
extern "C" JNIEXPORT void JNICALL
Java_app_nogarbo_leflac_NativeAirplay_health(JNIEnv* env, jobject, jlong ptr, jintArray output) {
    auto& s = session(ptr);
    const auto& ref = s.current;
    const jint fill = ref ? jint(ref->ring.availableRead() * 500 / ref->rate) : 0;
    const jint stats[] = {fill, jint(s.starved), jint(s.sender.requestedPackets())};
    env->SetIntArrayRegion(output, 0, 3, stats);
}
