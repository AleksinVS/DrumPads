#pragma once

#include <array>
#include <cstdint>
#include <vector>

namespace pads {

// Single audio-thread owner. Allocate and load one-shots before starting the stream.
class Mixer final {
public:
    static constexpr int kPads = 25;
    static constexpr int kKits = 3;
    static constexpr int kVoices = 48;
    static constexpr int kMaxTracks = 16;

    explicit Mixer(int sampleRate, int tracks = 1);
    Mixer(const Mixer&) = delete;
    Mixer& operator=(const Mixer&) = delete;

    // Copies mono PCM. Pass (pad, nullptr, 0, 0) to restore the built-in sounds.
    // Only call while stopped. Maximum 30 seconds, shared across all three kits.
    bool setSample(int padIndex, const float* mono, int frames, int sourceRate);

    // Zero-based indices. Gain [0,2], pan [-1,1], pitch in semitones [-24,24].
    void hit(int padIndex, int kitIndex, float gain, float pan, float pitchSemitones,
             int track = 0) noexcept;
    void render(float* interleavedStereo, int frameCount) noexcept;
    void reset() noexcept;

    // Unbounded mix for a single track, before effects and the master limiter.
    // An idle track returns false without touching the scratch buffer.
    bool renderTrack(int track, float* stereo, int frames) noexcept;
    static void limit(float* stereo, int frames) noexcept;

private:
    struct Voice {
        const float* data = nullptr;
        int frames = 0;
        int pad = -1;
        double position = 0;
        double step = 1;
        float left = 0, right = 0;
        int release = 0;
        std::uint64_t serial = 0;
    };

    struct VoicePool {
        std::array<Voice, kVoices> voices{};
        bool active = false;
    };

    const int rate_;
    const int releaseFrames_;
    std::array<std::array<std::vector<float>, kPads>, kKits> bank_;
    std::array<std::vector<float>, kPads> custom_;
    std::array<int, kPads> customRates_{};
    std::vector<VoicePool> tracks_;
    std::uint64_t serial_ = 0;
};

} // namespace pads
