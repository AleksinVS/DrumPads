#include "SongMixer.h"

#include <algorithm>
#include <cmath>

namespace pads {
namespace {

// A damped delay. Cut off inaudible values so quiet feedback never lingers
// in the subnormal range during long exports.
template<int N>
struct Delay {
    std::array<float, N> data{};
    int index = 0;
    float low = 0;

    float tap() const noexcept { return data[index]; }
    void write(float x) noexcept {
        low += .62f * (x - low);
        if (std::abs(low) < 1e-10f) low = 0;
        data[index] = low;
        if (++index == N) index = 0;
    }
    void reset() noexcept {
        data.fill(0);
        index = 0;
        low = 0;
    }
};

} // namespace

struct SongMixer::Effects {
    // Two shared post-fader sends. Disjoint frame ranges are rendered in
    // chunks to avoid allocating a separate stereo slab for each track.
    static constexpr int block = 512;
    std::array<float, block * 2> scratch, echo;
    std::array<float, block> room;
    Delay<13200> left, right; // 275 ms, ping-pong feedback
    Delay<743> a;
    Delay<911> b;
    Delay<1153> c;
    Delay<1381> d;
    bool echoActive = false, roomActive = false;

    void process(float* out, int frames) noexcept {
        if (echoActive) {
            for (int i = 0; i < frames * 2; i += 2) {
                const float l = left.tap(), r = right.tap();
                left.write(echo[i] + .36f * r);
                right.write(echo[i + 1] + .36f * l);
                out[i] += .46f * l;
                out[i + 1] += .46f * r;
            }
        }
        if (roomActive) {
            // Four incommensurate paths, mixed by a normalized Hadamard
            // matrix with a feedback gain of .62 for a short room decay.
            for (int i = 0; i < frames; ++i) {
                const float w = a.tap(), x = b.tap(), y = c.tap(), z = d.tap();
                const float source = room[i];
                a.write(source + .31f * (w + x + y + z));
                b.write(source + .31f * (w - x + y - z));
                c.write(source + .31f * (w + x - y - z));
                d.write(source + .31f * (w - x - y + z));
                out[2 * i]     += .23f * (w + y) + .11f * x;
                out[2 * i + 1] += .23f * (x + z) + .11f * y;
            }
        }
    }

    void reset() noexcept {
        left.reset();
        right.reset();
        a.reset();
        b.reset();
        c.reset();
        d.reset();
        echoActive = roomActive = false;
    }
};

SongMixer::SongMixer() : fx_(std::make_unique<Effects>()) {}
SongMixer::~SongMixer() = default;

bool SongMixer::sample(int pad, int rate, const float* mono, int frames) {
    return mixer_.setSample(pad, mono, frames, rate);
}

void SongMixer::hit(int track, int pad, int kit, float gain, float pan, float pitch) noexcept {
    mixer_.hit(pad, kit, gain, pan, pitch, track);
}

void SongMixer::mix(int track, float gain, float pan, float echo, float room) noexcept {
    if (track < 0 || track >= kTracks || !std::isfinite(gain) || !std::isfinite(pan) ||
        !std::isfinite(echo) || !std::isfinite(room)) return;
    gain = std::clamp(gain, 0.f, 2.f);
    pan = std::clamp(pan, -1.f, 1.f);
    strips_[track] = {gain * std::sqrt(1.f - pan), gain * std::sqrt(1.f + pan),
                      std::clamp(echo, 0.f, 1.f), std::clamp(room, 0.f, 1.f)};
}

void SongMixer::render(float* out, int frames) noexcept {
    if (!out) return;
    auto& fx = *fx_;
    while (frames > 0) {
        const int n = std::min(frames, Effects::block);
        std::fill_n(out, 2 * n, 0.f);
        std::fill_n(fx.echo.data(), 2 * n, 0.f);
        std::fill_n(fx.room.data(), n, 0.f);
        for (int track = 0; track < kTracks; ++track) {
            if (!mixer_.renderTrack(track, fx.scratch.data(), n)) continue;
            const auto& strip = strips_[track];
            // Muted tracks still advance so unmuting mid-tail stays in sync.
            if (strip.left == 0 && strip.right == 0) continue;
            fx.echoActive |= strip.echo > 0;
            fx.roomActive |= strip.room > 0;
            for (int i = 0; i < n; ++i) {
                const float l = fx.scratch[2*i] * strip.left;
                const float r = fx.scratch[2*i+1] * strip.right;
                out[2*i] += l;
                out[2*i+1] += r;
                fx.echo[2*i] += l * strip.echo;
                fx.echo[2*i+1] += r * strip.echo;
                fx.room[i] += .5f * (l + r) * strip.room;
            }
        }
        fx.process(out, n);
        Mixer::limit(out, n);
        out += 2 * n;
        frames -= n;
    }
}

void SongMixer::reset() noexcept {
    mixer_.reset();
    fx_->reset();
}

} // namespace pads

#ifdef __ANDROID__
#include <jni.h>

namespace {
struct SongHandle {
    static constexpr int kBlock = 4096;
    pads::SongMixer mixer;
    std::array<float, kBlock * 2> scratch;
};

SongHandle* song(jlong id) { return reinterpret_cast<SongHandle*>(id); }
}

#define SONG_FN(name) Java_dev_drumpads_SongNative_##name
extern "C" {

JNIEXPORT jlong JNICALL SONG_FN(create)(JNIEnv*, jobject) {
    return reinterpret_cast<jlong>(new SongHandle());
}

JNIEXPORT jboolean JNICALL SONG_FN(sample)(JNIEnv* env, jobject, jlong id, jint pad,
                                          jint rate, jfloatArray data) {
    if (!id || !data) return false;
    auto* samples = env->GetFloatArrayElements(data, nullptr);
    if (!samples) return false;
    const bool ok = song(id)->mixer.sample(pad, rate, samples, env->GetArrayLength(data));
    env->ReleaseFloatArrayElements(data, samples, JNI_ABORT);
    return ok;
}

JNIEXPORT void JNICALL SONG_FN(hit)(JNIEnv*, jobject, jlong id, jint track, jint pad, jint kit,
                                    jfloat gain, jfloat pan, jfloat pitch) {
    if (id) song(id)->mixer.hit(track, pad, kit, gain, pan, pitch);
}

JNIEXPORT void JNICALL SONG_FN(mix)(JNIEnv*, jobject, jlong id, jint track, jfloat gain,
                                    jfloat pan, jfloat echo, jfloat room) {
    if (id) song(id)->mixer.mix(track, gain, pan, echo, room);
}

JNIEXPORT void JNICALL SONG_FN(render)(JNIEnv* env, jobject, jlong id, jfloatArray output,
                                      jint offset, jint frames) {
    if (!id || !output || offset < 0 || frames <= 0 ||
        offset > env->GetArrayLength(output) / 2 - frames) return;
    auto& handle = *song(id);
    while (frames > 0) {
        const int count = std::min<int>(SongHandle::kBlock, frames);
        handle.mixer.render(handle.scratch.data(), count);
        // Offsets are stereo frames; never copy or overwrite a preceding hit.
        env->SetFloatArrayRegion(output, 2 * offset, 2 * count, handle.scratch.data());
        if (env->ExceptionCheck()) return;
        offset += count;
        frames -= count;
    }
}

JNIEXPORT void JNICALL SONG_FN(reset)(JNIEnv*, jobject, jlong id) {
    if (id) song(id)->mixer.reset();
}

JNIEXPORT void JNICALL SONG_FN(close)(JNIEnv*, jobject, jlong id) { delete song(id); }
}
#endif
