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

    explicit Mixer(int sampleRate);
    Mixer(const Mixer&) = delete;
    Mixer& operator=(const Mixer&) = delete;

    // Copies mono PCM. Pass (pad, nullptr, 0, 0) to restore the built-in sounds.
    // Only call while stopped. Maximum 30 seconds, shared across all three kits.
    bool setSample(int padIndex, const float* mono, int frames, int sourceRate);

    // Zero-based indices. Gain [0,2], pan [-1,1], pitch in semitones [-24,24].
    void hit(int padIndex, int kitIndex, float gain, float pan, float pitchSemitones) noexcept;
    void render(float* interleavedStereo, int frameCount) noexcept;
    void reset() noexcept;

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

    const int rate_;
    const int releaseFrames_;
    std::array<std::array<std::vector<float>, kPads>, kKits> bank_;
    std::array<std::vector<float>, kPads> custom_;
    std::array<int, kPads> customRates_{};
    std::array<Voice, kVoices> voices_{};
    std::uint64_t serial_ = 0;
};

} // namespace pads
