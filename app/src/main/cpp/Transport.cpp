#include "Transport.h"
#include "Mixer.h"

#include <algorithm>
#include <cmath>

namespace pads {
namespace {

static_assert(Transport::kPadCount == Mixer::kPads);

int64_t framesUntil(int64_t distance, int64_t step) noexcept {
    return (distance + step - 1) / step;
}

bool validPad(int pad) noexcept {
    return pad >= 0 && pad < Transport::kPadCount;
}

} // namespace

Transport::Tone::Tone(float frequency, float amplitude, int sampleRate) noexcept {
    const float angle = 6.28318530718f * frequency / std::clamp(sampleRate, 8000, 192000);
    coefficient = 2.0f * std::cos(angle);
    initial = amplitude * std::sin(angle);
}

Transport::Transport(int sampleRate, Mixer& mixer) noexcept
    : mixer_(mixer),
      unitsPerTick_(60LL * std::clamp(sampleRate, 8000, 192000)),
      unitsPerBeat_(unitsPerTick_ * Pattern::kTicksPerQuarter),
      loop_(8 * unitsPerBeat_),
      beatTone_(1050, 0.18f, sampleRate),
      accentTone_(1550, 0.25f, sampleRate),
      clickLength_(std::clamp(sampleRate, 8000, 192000) / 80) {}

void Transport::setPad(int pad, float gain, float pan, float pitch) noexcept {
    if (validPad(pad)) pads_[pad] = {gain, pan, pitch};
}

void Transport::setBpm(int bpm) noexcept {
    step_ = static_cast<int64_t>(std::clamp(bpm, 50, 220)) * Pattern::kTicksPerQuarter;
}

void Transport::setLoop(int bars, int numerator, int denominator) noexcept {
    if (bars < 1 || bars > 32 || numerator < 1 || numerator > 16) return;
    if (denominator != 2 && denominator != 4 && denominator != 8 && denominator != 16) return;
    const int64_t beat = unitsPerTick_ * (4 * Pattern::kTicksPerQuarter / denominator);
    const int64_t length = bars * numerator * beat;
    // Equal-duration meters (e.g. 3/4 and 6/8) still have different clicks.
    if (length == loop_ && beat == unitsPerBeat_ && numerator == beatsPerBar_) return;
    stop();
    beatsPerBar_ = numerator;
    unitsPerBeat_ = beat;
    loop_ = length;
    while (pattern_.count > 0 &&
           pattern_.events[pattern_.count - 1].tick * unitsPerTick_ >= loop_) {
        --pattern_.count;
    }
}

void Transport::setMetronome(bool enabled) noexcept {
    metronome_ = enabled;
    if (!enabled) clickLeft_ = 0;
}

void Transport::trigger(int pad) noexcept {
    const Pad& p = pads_[pad];
    mixer_.hit(pad, kit_, p.gain, p.pan, p.pitch);
}

void Transport::hit(int pad) noexcept {
    if (!validPad(pad)) return;
    if (armed_) {
        armed_ = false;
        playing_ = true;
        recordLeft_ = loop_;
    }
    if (recordLeft_ > 0 && !isFull()) {
        // Consume previously recorded notes at this exact position first.
        // Insert behind the cursor so the live hit doesn't double-trigger.
        playDue();
        auto& events = pattern_.events;
        uint32_t tick = static_cast<uint32_t>(position_ / unitsPerTick_);
        if (nextHit_ > 0) tick = std::max(tick, events[nextHit_ - 1].tick);
        std::move_backward(events.begin() + nextHit_, events.begin() + pattern_.count,
                           events.begin() + pattern_.count + 1);
        events[nextHit_++] = {tick, pad};
        ++pattern_.count;
        if (isFull()) recordLeft_ = 0;
    }
    trigger(pad);
}

void Transport::toggleStep(int pad, int step) noexcept {
    constexpr uint32_t ticks = Pattern::kTicksPerStep;
    const auto steps = static_cast<uint32_t>(loop_ / (unitsPerTick_ * ticks));
    if (!validPad(pad) || step < 0 || static_cast<uint32_t>(step) >= steps) return;
    const auto cell = static_cast<uint32_t>(step);
    auto& events = pattern_.events;
    int kept = 0;
    int consumed = 0;
    for (int i = 0; i < pattern_.count; ++i) {
        const auto& event = events[i];
        if (event.pad == pad && ((event.tick + ticks / 2) / ticks) % steps == cell) {
            if (i < nextHit_) ++consumed;
        } else {
            if (kept != i) events[kept] = event;
            ++kept;
        }
    }
    if (kept != pattern_.count) {
        pattern_.count = kept;
        nextHit_ -= consumed;
        return;
    }
    if (isFull()) return;

    const uint32_t tick = cell * ticks;
    const auto end = events.begin() + kept;
    const auto at = std::upper_bound(events.begin(), end, tick,
        [](uint32_t t, const HitEvent& e) { return t < e.tick; });
    // Preserve the playhead. The first frame at or after a tick is still
    // eligible, including fractional frame remainders after loop wrap.
    const auto firstUnplayed = events.begin() + nextHit_;
    if (at < firstUnplayed || (at == firstUnplayed && tick * unitsPerTick_ + step_ <= position_)) {
        ++nextHit_;
    }
    std::move_backward(at, end, end + 1);
    *at = {tick, pad};
    ++pattern_.count;
    if (isFull()) {
        armed_ = false;
        recordLeft_ = 0;
    }
}

void Transport::play() noexcept {
    armed_ = false;
    recordLeft_ = 0;
    playing_ = true;
}

void Transport::stop() noexcept {
    playing_ = false;
    armed_ = false;
    position_ = recordLeft_ = 0;
    nextHit_ = nextBeat_ = clickLeft_ = 0;
    flashes_ = 0;
    mixer_.reset();
}

void Transport::record() noexcept {
    if (isRecording()) {
        armed_ = false;
        recordLeft_ = 0;
    } else if (!isFull()) {
        if (!playing_ && pattern_.count == 0) {
            armed_ = true;
        } else {
            playing_ = true;
            recordLeft_ = loop_;
        }
    }
}

void Transport::clear() noexcept {
    stop();
    pattern_.count = 0;
}

void Transport::startClick(bool accent) noexcept {
    const Tone tone = accent ? accentTone_ : beatTone_;
    coefficient_ = tone.coefficient;
    previous_ = 0;
    current_ = tone.initial;
    clickLeft_ = clickLength_;
}

void Transport::addClick(float* output, int frames) noexcept {
    const int count = std::min(frames, clickLeft_);
    for (int i = 0; i < count; ++i) {
        const float envelope = static_cast<float>(clickLeft_--) / clickLength_;
        const float click = current_ * envelope * envelope;
        const float next = coefficient_ * current_ - previous_;
        previous_ = current_;
        current_ = next;
        for (int channel = 0; channel < 2; ++channel) {
            float& sample = output[2 * i + channel];
            sample = std::clamp(sample + click, -1.0f, 1.0f);
        }
    }
}

void Transport::playDue() noexcept {
    if (nextBeat_ * unitsPerBeat_ <= position_) {
        if (metronome_) startClick(nextBeat_ % beatsPerBar_ == 0);
        ++nextBeat_;
    }
    // At a different sample rate or tempo the last tick of an imported
    // pattern may fall between the last available frame and the loop end.
    while (nextHit_ < pattern_.count) {
        const HitEvent& event = pattern_.events[nextHit_];
        if (event.tick * unitsPerTick_ > position_ && position_ + step_ < loop_) break;
        trigger(event.pad);
        flashes_ |= uint32_t{1} << event.pad;
        ++nextHit_;
    }
}

void Transport::render(float* output, int frameCount) noexcept {
    if (!output || frameCount <= 0) return;
    if (!playing_) {
        mixer_.render(output, frameCount);
        return;
    }
    while (frameCount > 0) {
        playDue();
        int64_t boundary = nextBeat_ * unitsPerBeat_;
        if (nextHit_ < pattern_.count) {
            const int64_t hitAt = pattern_.events[nextHit_].tick * unitsPerTick_;
            boundary = std::min(boundary, std::min(hitAt, loop_ - step_));
        }
        const int frames = static_cast<int>(
            std::min<int64_t>(frameCount, framesUntil(boundary - position_, step_)));
        mixer_.render(output, frames);
        if (clickLeft_) addClick(output, frames);
        output += frames * 2;
        frameCount -= frames;
        const int64_t elapsed = frames * step_;
        position_ += elapsed;
        recordLeft_ = std::max<int64_t>(0, recordLeft_ - elapsed);
        if (position_ >= loop_) {
            position_ -= loop_;
            nextHit_ = nextBeat_ = 0;
            // Keep the mixer running so cymbals and other tails cross the seam.
        }
    }
}

uint32_t Transport::takeFlashes() noexcept {
    const uint32_t result = flashes_;
    flashes_ = 0;
    return result;
}

float Transport::progress() const noexcept {
    return static_cast<float>(static_cast<double>(position_) / loop_);
}

int Transport::loopFrames() const noexcept {
    return static_cast<int>(framesUntil(loop_, step_));
}

void Transport::exportPattern(Pattern& out) const noexcept {
    out.count = pattern_.count;
    std::copy_n(pattern_.events.begin(), out.count, out.events.begin());
}

void Transport::importPattern(const Pattern& in) noexcept {
    clear();
    const int count = std::clamp(in.count, 0, Pattern::kMaxEvents);
    for (int i = 0; i < count; ++i) {
        const HitEvent& event = in.events[i];
        if (!validPad(event.pad) || event.tick * unitsPerTick_ >= loop_) continue;
        if (pattern_.count && event.tick < pattern_.events[pattern_.count - 1].tick) continue;
        pattern_.events[pattern_.count++] = event;
    }
}

} // namespace pads
