#pragma once

#include <array>
#include <cstdint>

namespace pads {

class Mixer;

struct HitEvent {
    uint32_t tick = 0;
    int pad = 0;
};

// Sorted, unquantized note starts. BPM, loop length and pad controls belong
// to the session. Set them before importing a pattern on another renderer.
struct Pattern {
    static constexpr int kMaxEvents = 2048;
    static constexpr uint32_t kTicksPerQuarter = 1000000;
    static constexpr uint32_t kTicksPerStep = kTicksPerQuarter / 4;
    int count = 0;
    std::array<HitEvent, kMaxEvents> events{};
};

// Single-owner audio-thread object. The caller serializes commands and
// render calls. Neither rendering nor editing allocates dynamic storage.
class Transport {
public:
    static constexpr int kPadCount = 25;

    Transport(int sampleRate, Mixer& mixer) noexcept;
    void setPad(int pad, float gain, float pan, float pitchSemitones) noexcept;
    void setKit(int kit) noexcept { kit_ = kit; }
    void setBpm(int bpm) noexcept;
    // Applies the meter and length together. Changes stop playback and trim
    // only hits at or beyond the new end. BPM always counts quarter notes.
    void setLoop(int bars, int numerator, int denominator) noexcept;
    void setMetronome(bool enabled) noexcept;
    // The mode is sampled at each loop boundary. Changing it never starts a take.
    void setContinuous(bool enabled) noexcept { continuous_ = enabled; }

    void hit(int pad) noexcept;
    // Toggle the nearest sixteenth-note cell, wrapping across the loop seam.
    // Removing a cell removes all unquantized hits assigned to it.
    void toggleStep(int pad, int step) noexcept;
    void play() noexcept;
    void stop() noexcept;
    // On an empty, stopped timeline the first hit starts the clock.
    // Otherwise overdub starts immediately, at zero if stopped. A second
    // record command ends the take. By default the next loop boundary does too.
    void record() noexcept;
    void clear() noexcept;
    void render(float* interleavedStereo, int frameCount) noexcept;

    uint32_t takeFlashes() noexcept;
    bool isPlaying() const noexcept { return playing_; }
    bool isRecording() const noexcept { return recording_; }
    bool isArmed() const noexcept { return recording_ && !playing_; }
    bool isFull() const noexcept { return pattern_.count >= Pattern::kMaxEvents; }
    float progress() const noexcept;
    int eventCount() const noexcept { return pattern_.count; }
    // Number of stereo frames in the first traversal from position zero.
    int loopFrames() const noexcept;
    void exportPattern(Pattern& out) const noexcept;
    void importPattern(const Pattern& in) noexcept;

private:
    struct Pad {
        float gain = 1.0f;
        float pan = 0.0f;
        float pitch = 0.0f;
    };

    void trigger(int pad) noexcept;
    void playDue() noexcept;
    void startClick(bool accent) noexcept;
    void addClick(float* output, int frames) noexcept;

    Mixer& mixer_;
    Pattern pattern_;
    std::array<Pad, kPadCount> pads_{};
    int kit_ = 0;
    uint32_t flashes_ = 0;
    bool playing_ = false;
    bool recording_ = false;
    bool continuous_ = false;
    bool metronome_ = false;

    // Rational musical clock. One tick = 60 * sampleRate units, and one
    // output frame advances by BPM * kTicksPerQuarter units. Carry fractional
    // frames over loop boundaries, even across a tempo change.
    const int64_t unitsPerTick_;
    int64_t step_ = 120LL * Pattern::kTicksPerQuarter;
    int beatsPerBar_ = 4;
    int64_t unitsPerBeat_;
    int64_t loop_;
    int64_t position_ = 0;
    int nextHit_ = 0;
    int nextBeat_ = 0;

    struct Tone {
        Tone(float frequency, float amplitude, int sampleRate) noexcept;
        float coefficient;
        float initial;
    };
    const Tone beatTone_;
    const Tone accentTone_;
    const int clickLength_;
    int clickLeft_ = 0;
    float coefficient_ = 0;
    float current_ = 0;
    float previous_ = 0;
};

} // namespace pads
