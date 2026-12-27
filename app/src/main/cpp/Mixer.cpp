#include "Mixer.h"

#include <algorithm>
#include <cmath>
#include <utility>

namespace pads {
namespace {

constexpr float tau = 6.28318530718f;
constexpr int closedHat = 2, openHat = 3;

struct Kit {
    float tuning, sustain, rattle, drive, cutoff;
};
constexpr Kit kits[Mixer::kKits] = {
    {1.00f, 1.00f, 1.00f, 0.60f, 20000.f}, // Studio
    {1.13f, 1.14f, 0.65f, 1.80f, 18000.f}, // Pulse
    {0.86f, 0.80f, 1.25f, 2.40f,  6500.f}, // Dust
};

// Each instrument is layered once at the output rate. Times below are in ms,
// with decay expressed as the time to fall by 1/e. No synthesis in render().
class Drum {
    const int rate;
    const Kit kit;
    const bool pulse;
    std::uint32_t seed;
    std::vector<float> pcm;

    int samples(float ms) const { return static_cast<int>(rate * ms * .001f); }
    float pole(float hz) const { return 1.f - std::exp(-tau * hz / rate); }

    int end(float decay, int start = 0) {
        const int stop = start + samples(5.5f * decay);
        if (static_cast<int>(pcm.size()) < stop) pcm.resize(stop);
        return stop;
    }

    // Damped resonator, using a fixed complex rotation for stationary modes.
    void tone(float hz, float decay, float gain, float bend = 0, float glide = 10) {
        const float omega = tau * hz * kit.tuning / rate;
        if (omega >= tau * .46f) return;
        const float duration = decay * kit.sustain;
        const int stop = end(duration);
        const float damp = std::exp(-1000.f / (duration * rate));
        if (bend == 0) {
            const float c = damp * std::cos(omega), s = damp * std::sin(omega);
            float a = gain, b = 0;
            for (int i = 0; i < stop; ++i) {
                pcm[i] += b;
                const float next = c * a - s * b;
                b = s * a + c * b;
                a = next;
            }
        } else {
            float sweep = tau * bend * kit.tuning / rate;
            const float slide = std::exp(-1000.f / (glide * rate));
            float phase = 0;
            for (int i = 0; i < stop; ++i) {
                pcm[i] += gain * std::sin(phase);
                phase += omega + sweep;
                if (phase > tau) phase -= tau;
                sweep *= slide;
                gain *= damp;
            }
        }
    }

    // Deterministic noise with high-pass and low-pass stages, onset and offset.
    void noise(float low, float high, float decay, float gain,
               float attack = .15f, float delay = 0) {
        const int start = samples(delay);
        const float duration = decay * kit.sustain;
        const int stop = end(duration, start);
        const float damp = std::exp(-1000.f / (duration * rate));
        const float lo = pole(low * kit.tuning), hi = pole(high * kit.tuning);
        const float rise = 1.f / std::max(1, samples(attack));
        float dc = 0, smooth = 0;
        gain *= kit.rattle;
        for (int i = start; i < stop; ++i) {
            seed ^= seed << 13;
            seed ^= seed >> 17;
            seed ^= seed << 5;
            const float value = static_cast<float>(seed >> 8) / 8388608.f - 1.f;
            dc += lo * (value - dc);
            smooth += hi * (value - dc - smooth);
            pcm[i] += gain * smooth * std::min(1.f, (i - start) * rise);
            gain *= damp;
        }
    }

    void metal(float base, float decay, float gain) {
        constexpr float ratios[] = {1, 1.171f, 1.417f, 1.643f, 2.185f, 2.789f, 3.861f, 4.397f};
        for (float r : ratios)
            tone(base * r, decay / std::sqrt(r), gain / std::sqrt(r));
    }

public:
    Drum(int sampleRate, int kitIndex, int padIndex)
        : rate(sampleRate), kit(kits[kitIndex]), pulse(kitIndex == 1),
          seed(0x15a3b4cfu + 379u * padIndex + 53987u * kitIndex) {}

    std::vector<float> build(int pad) {
        float peak = .88f;
        switch (pad) {
            case 0: // Kick
                tone(53, 98, 1, pulse ? 172.f : 104.f, pulse ? 16.f : 12.f);
                tone(106, 56, .26f, 94, 8);
                tone(840, 3, .24f, 720, 1.6f);
                noise(1200, 8600, 3, .55f);
                peak = .98f;
                break;
            case 1: // Snare
                tone(184, 48, .65f, 89, 8);
                tone(329, 31, .3f, 75, 4);
                tone(515, 22, .18f);
                noise(800, 10900, pulse ? 89.f : 62.f, 1.25f);
                noise(3600, 14000, 13, .7f);
                peak = .98f;
                break;
            case closedHat:
            case openHat: {
                const float decay = pad == closedHat ? 19.f : 133.f;
                metal(4160, decay, pulse ? .17f : .07f);
                noise(6200, 17500, decay, 1.5f);
                noise(3100, 13000, 6, .6f);
                peak = .58f;
                break;
            }
            case 4: // Clap: short flams feed a diffuse tail.
                for (float delay : {0.f, 9.f, 17.f, 26.f}) noise(690, 4400, 5, 1.25f, .4f, delay);
                noise(900, 5900, 58, .77f, 2, 26);
                break;
            case 5: case 6: case 7: { // Toms
                const float hz = pad == 5 ? 102.f : pad == 6 ? 142.f : 190.f;
                tone(hz, 118.f - (pad - 5) * 13.f, .96f, hz * .38f, 23);
                tone(hz * 1.59f, 65, .35f, 34, 24);
                tone(hz * 2.38f, 29, .16f);
                noise(400, 7000, 9, .8f);
                break;
            }
            case 8: // Rim
                tone(486, 13, .7f);
                tone(1663, 18, .49f);
                tone(2190, 9, .25f);
                noise(2100, 9000, 6, .82f);
                break;
            case 9: // Crash
                metal(2380, 248, .065f);
                noise(1800, 12400, 312, 1.1f, 9);
                noise(7100, 17000, 159, 1.1f);
                peak = .72f;
                break;
            case 10: // Ride
                tone(2915, 220, .22f);
                metal(1580, 294, .115f);
                noise(4700, 15000, 245, .77f, 6);
                noise(800, 9800, 7, .82f);
                peak = .62f;
                break;
            case 11: // Shaker
                noise(3600, 14500, 34, 1, 14);
                noise(5600, 17000, 17, .4f, 5, 12);
                peak = .52f;
                break;
            case 12: // Cowbell
                for (float f : {541.f, 806.f}) {
                    tone(f, 80, .57f);
                    tone(3 * f, 43, .21f);
                    tone(5 * f, 21, .08f);
                }
                noise(1800, 9600, 4, .45f);
                peak = .67f;
                break;
            case 13: // Clave
                tone(2250, 17, .84f, 135, 2);
                tone(3350, 8, .26f);
                noise(1200, 9500, 5, .47f);
                peak = .70f;
                break;
            case 14: // Snap
                tone(712, 7, .42f, 370, 1.5f);
                noise(1150, 7400, 9, 1.2f);
                noise(820, 4600, 29, .43f, 1, 7);
                break;
            case 15: // Tambourine
                metal(3610, 71, .1f);
                noise(4800, 16000, 64, 1, 2);
                noise(5400, 14500, 47, .83f, 2, 21);
                noise(3600, 14800, 31, .5f, 3, 43);
                peak = .65f;
                break;
            case 16: // Sub kick
                tone(43, 251, 1, 119, 18);
                tone(86, 155, .28f, 238, 18);
                tone(129, 106, .14f, 357, 18);
                noise(300, 6400, 4, .27f);
                break;
            case 17: // Stick
                tone(1190, 7, .65f);
                tone(3640, 8, .51f);
                noise(1900, 13400, 6, .96f);
                peak = .70f;
                break;
            case 18: // Bell
                tone(842, 262, .42f);
                tone(1689, 208, .26f);
                tone(2295, 115, .29f);
                tone(4100, 62, .14f);
                noise(1200, 7500, 9, .28f);
                peak = .60f;
                break;
            case 19: // Bongo
                tone(361, 58, 1, 82, 16);
                tone(572, 38, .52f, 103, 13);
                noise(720, 6200, 8, .67f);
                break;
            case 20: // Conga
                tone(225, 77, 1, 57, 14);
                tone(390, 40, .52f, 100, 8);
                tone(710, 18, .22f);
                noise(450, 4500, 13, .88f);
                break;
            case 21: // Wood
                tone(824, 31, .84f);
                tone(1291, 16, .64f);
                tone(2873, 12, .23f);
                noise(1000, 8300, 6, .42f);
                peak = .75f;
                break;
            case 22: // Cabasa
                for (float delay : {0.f, 12.f, 27.f, 38.f, 52.f, 73.f})
                    noise(1900, 8000, 12, 1.f - delay * .007f, 3, delay);
                peak = .63f;
                break;
            case 23: // Zap
                tone(85, 79, .76f, pulse ? 2390.f : 1510.f, 41);
                tone(144, 43, .24f, 2870, 32);
                noise(200, 8200, 6, .31f);
                peak = .65f;
                break;
            case 24: // Splash
                metal(3170, 87, .1f);
                noise(4150, 16700, 126, 1.42f, 4);
                noise(1300, 9600, 19, .68f);
                peak = .68f;
                break;
        }

        const float cutoff = pole(kit.cutoff);
        float previous = 0, maximum = .00001f;
        const float tail = 1.f / samples(5);
        const int count = static_cast<int>(pcm.size());
        for (int i = 0; i < count; ++i) {
            previous += cutoff * (pcm[i] - previous);
            const float x = kit.drive * previous;
            const float edge = std::min({1.f, i * 10000.f / rate, (count - 1 - i) * tail});
            pcm[i] = edge * x / std::sqrt(1.f + x * x);
            maximum = std::max(maximum, std::abs(pcm[i]));
        }
        for (auto& sample : pcm) sample *= peak / maximum;
        return std::move(pcm);
    }
};

// Memoryless, unity below the knee. No look-ahead or extra buffering.
float softLimit(float x) noexcept {
    const float excess = std::abs(x) - .75f;
    if (excess <= 0) return x;
    return std::copysign(1.f - .0625f / (.25f + excess), x);
}

bool hat(int index) noexcept { return index == closedHat || index == openHat; }

} // namespace

Mixer::Mixer(int sampleRate, int tracks)
    : rate_(std::clamp(sampleRate, 8000, 192000)), releaseFrames_(rate_ / 250),
      tracks_(std::clamp(tracks, 1, kMaxTracks)) {
    for (int kit = 0; kit < kKits; ++kit)
        for (int pad = 0; pad < kPads; ++pad)
            bank_[kit][pad] = Drum(rate_, kit, pad).build(pad);
}

bool Mixer::setSample(int pad, const float* mono, int frames, int rate) {
    if (pad < 0 || pad >= kPads) return false;
    const bool clear = !mono && !frames;
    if (!clear && (!mono || rate < 8000 || rate > 192000 || frames < 1 || frames > rate * 30))
        return false;

    std::vector<float> replacement;
    if (!clear) {
        replacement.resize(frames);
        for (int i = 0; i < frames; ++i) {
            if (!std::isfinite(mono[i])) return false;
            replacement[i] = std::clamp(mono[i], -1.f, 1.f);
        }
    }
    for (auto& pool : tracks_)
        for (auto& v : pool.voices) if (v.pad == pad) v = {};
    custom_[pad].swap(replacement);
    customRates_[pad] = rate;
    return true;
}

void Mixer::hit(int pad, int kit, float gain, float pan, float pitch, int track) noexcept {
    if (track < 0 || track >= static_cast<int>(tracks_.size()) ||
        pad < 0 || pad >= kPads || kit < 0 || kit >= kKits || gain <= 0 ||
        !std::isfinite(gain) || !std::isfinite(pan) || !std::isfinite(pitch)) return;

    auto& pool = tracks_[track];
    pool.active = true;
    Voice* slot = nullptr;
    Voice* oldest = &pool.voices.front();
    for (auto& voice : pool.voices) {
        if (!voice.data) {
            if (!slot) slot = &voice;
        } else {
            if (voice.serial < oldest->serial) oldest = &voice;
            if (hat(pad) && hat(voice.pad) && !voice.release)
                voice.release = releaseFrames_;
        }
    }
    if (!slot) slot = oldest;
    const bool imported = !custom_[pad].empty();
    const auto& pcm = imported ? custom_[pad] : bank_[kit][pad];
    const double ratio = imported ? double(customRates_[pad]) / rate_ : 1.;
    gain = std::min(gain, 2.f);
    pan = std::clamp(pan, -1.f, 1.f);
    const double step = ratio * std::exp2(std::clamp(pitch, -24.f, 24.f) / 12.f);
    *slot = {pcm.data(), static_cast<int>(pcm.size()), pad, 0, step,
             gain * std::sqrt(.5f * (1.f - pan)), gain * std::sqrt(.5f * (1.f + pan)),
             0, ++serial_};
}

void Mixer::render(float* out, int frames) noexcept {
    if (!out || frames <= 0) return;
    if (renderTrack(0, out, frames)) limit(out, frames);
    else std::fill_n(out, 2 * frames, 0.f);
}

bool Mixer::renderTrack(int track, float* out, int frames) noexcept {
    if (!out || frames <= 0 || track < 0 || track >= static_cast<int>(tracks_.size())) return false;
    auto& pool = tracks_[track];
    if (!pool.active) return false;
    pool.active = false;
    std::fill_n(out, 2 * frames, 0.f);
    for (auto& v : pool.voices) {
        if (!v.data) continue;
        for (int f = 0; f < frames; ++f) {
            const int i = static_cast<int>(v.position);
            const float next = i + 1 < v.frames ? v.data[i + 1] : 0.f;
            float x = v.data[i] + (next - v.data[i]) * static_cast<float>(v.position - i);
            const bool fading = v.release > 0;
            if (fading) x *= static_cast<float>(v.release--) / releaseFrames_;
            out[2 * f] += x * v.left;
            out[2 * f + 1] += x * v.right;
            v.position += v.step;
            if (v.position >= v.frames || (fading && v.release == 0)) {
                v.data = nullptr;
                break;
            }
        }
        if (v.data) pool.active = true;
    }
    return true;
}

void Mixer::limit(float* out, int frames) noexcept {
    for (int i = 0; i < 2 * frames; ++i) out[i] = softLimit(out[i]);
}

void Mixer::reset() noexcept {
    for (auto& pool : tracks_) pool = {};
    serial_ = 0;
}

} // namespace pads
