#pragma once

#include "Mixer.h"

#include <memory>

namespace pads {

// Single-worker mixer. Backing samples are held only once, independent of
// the number of tracks. The same renderer runs during playback and export.
class SongMixer final {
public:
    static constexpr int kRate = 48000;
    static constexpr int kTracks = Mixer::kMaxTracks;

    SongMixer();
    ~SongMixer();
    bool sample(int pad, int rate, const float* mono, int frames);
    void hit(int track, int pad, int kit, float gain, float pan, float pitch) noexcept;
    void mix(int track, float gain, float pan, float echo, float room) noexcept;
    void render(float* stereo, int frames) noexcept;
    void reset() noexcept;

private:
    struct Strip {
        float left = 1, right = 1, echo = 0, room = 0;
    };
    struct Effects;
    Mixer mixer_{kRate, kTracks};
    std::array<Strip, kTracks> strips_{};
    std::unique_ptr<Effects> fx_;
};

} // namespace pads
