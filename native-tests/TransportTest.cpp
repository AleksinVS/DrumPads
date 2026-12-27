#include "../app/src/main/cpp/Mixer.h"
#include "../app/src/main/cpp/Transport.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <vector>

namespace {
using pads::Mixer;
using pads::Pattern;
using pads::Transport;

constexpr int kRate = 48000;
constexpr int kBeat = kRate / 2;
constexpr int kBar = kBeat * 4;
constexpr uint32_t kQuarter = Pattern::kTicksPerQuarter;

void check(bool value, int line) {
    if (!value) {
        std::fprintf(stderr, "Transport assertion failed at line %d\n", line);
        std::abort();
    }
}
#define CHECK(expression) check((expression), __LINE__)

void advance(Transport& t, int frames) {
    float buffer[2 * 191];
    while (frames > 0) {
        const int n = std::min(frames, 191);
        t.render(buffer, n);
        frames -= n;
    }
}

void firstTakeAndOverdub(Mixer& mixer) {
    Transport t(kRate, mixer);
    CHECK(t.loopFrames() == 2 * kBar);
    t.setLoop(1, 4, 4);
    t.record();
    advance(t, 123);
    t.hit(-1);
    t.hit(25);
    CHECK(t.isArmed() && t.isRecording() && !t.isPlaying() && !t.eventCount());
    t.record();
    CHECK(!t.isRecording());
    t.record();
    t.setPad(24, 0.5f, -1.0f, 12.0f);
    t.hit(24);
    CHECK(!t.isArmed() && t.isPlaying() && t.isRecording());
    float buffer[4];
    t.render(buffer, 2);
    CHECK(buffer[0] == 0.125f && buffer[1] == 0 && buffer[2] == 0);
    CHECK(!t.takeFlashes()); // First hit monitored once, not replayed.
    advance(t, kBeat - 2);
    t.hit(0);
    advance(t, 3 * kBeat);
    CHECK(!t.isRecording() && t.isPlaying() && t.eventCount() == 2);
    t.render(buffer, 2);
    CHECK(buffer[0] == 0.125f && t.takeFlashes() == (1u << 24));
    CHECK(!t.takeFlashes());

    advance(t, kBeat - 2);
    t.record(); // Overdub begins one beat into the loop.
    t.hit(1);   // At the same instant as a previously recorded event.
    CHECK(t.takeFlashes() == 1u);
    advance(t, 3 * kBeat);
    CHECK(!t.isRecording() && t.isPlaying() && !t.takeFlashes());
    t.record();
    CHECK(t.isRecording() && !t.isArmed());
    t.hit(1); // Insert at the beginning, ahead of the second beat.
    advance(t, kBeat);
    CHECK(t.isRecording() && t.takeFlashes() == (1u << 24));
    advance(t, 1);
    CHECK(t.takeFlashes() == 3u);
    t.stop();
    CHECK(t.progress() == 0 && !t.isPlaying());
    t.play();
    advance(t, 1);
    CHECK(t.takeFlashes() == ((1u << 24) | 2u));

    Pattern out;
    t.exportPattern(out);
    CHECK(out.count == 4 && out.events[0].tick == 0 && out.events[1].tick == 0);
    CHECK(out.events[2].tick == kQuarter && out.events[3].tick == kQuarter);
    t.clear();
    CHECK(!t.isPlaying() && !t.eventCount());
    t.importPattern(out);
    t.record();
    CHECK(t.isPlaying() && t.isRecording() && !t.isArmed());
    t.record();
    CHECK(!t.isRecording() && t.isPlaying());
    t.clear();
}

void recordToLoopEnd(Mixer& mixer) {
    Transport t(kRate, mixer);
    t.setLoop(3, 7, 8);
    t.setBpm(137);
    // At 137 BPM the boundary falls between frames. Round cumulative time.
    const auto boundary = [](int pass) {
        return static_cast<int>((pass * 21LL * kRate * 30 + 136) / 137);
    };
    t.toggleStep(24, 0);
    t.play();
    const int start = boundary(1) / 2;
    advance(t, start);
    CHECK(t.takeFlashes() == (1u << 24));
    t.record();
    t.hit(24);
    advance(t, boundary(1) - start - 1);
    CHECK(t.isRecording() && t.eventCount() == 2);
    t.hit(24); // Still eligible on the very last frame.
    float block[8];
    t.render(block, 4); // One frame in the take, three in the next pass.
    CHECK(!t.isRecording() && !t.isArmed() && t.isPlaying());
    CHECK(t.eventCount() == 3 && t.takeFlashes() == (1u << 24));
    CHECK(block[0] > 0 && block[2] > 0 && block[6] == 0);
    t.hit(24);
    t.render(block, 1);
    CHECK(block[0] > 0 && t.eventCount() == 3); // Live monitoring only.

    int total = boundary(1) + 4;
    for (int pass = 2; pass <= 5; ++pass) {
        advance(t, boundary(pass) - total);
        CHECK(t.isPlaying() && !t.isRecording() && t.takeFlashes() == (1u << 24));
        t.hit(24);
        CHECK(t.eventCount() == 3);
        total = boundary(pass);
    }

    advance(t, start);
    t.record(); // A single press resumes at the current position.
    CHECK(t.isRecording() && !t.isArmed());
    t.hit(24);
    advance(t, boundary(6) - total - start - 1);
    CHECK(t.isRecording() && t.eventCount() == 4);
    advance(t, 1);
    CHECK(!t.isRecording() && t.isPlaying());
    t.clear();
}

void continuousRecording(Mixer& mixer) {
    Transport t(kRate, mixer);
    t.setLoop(2, 7, 8);
    const int loop = 7 * kBeat;
    t.setContinuous(true);
    CHECK(!t.isRecording() && !t.isPlaying());
    t.record();
    advance(t, 123);
    CHECK(t.isArmed() && t.progress() == 0);
    t.hit(24);
    advance(t, kBeat);
    t.hit(1);
    advance(t, loop - kBeat / 2);
    CHECK(t.isRecording() && t.isPlaying() && !t.isArmed());
    t.hit(2); // Insert between the two hits from the first pass.
    advance(t, loop);
    t.hit(3);
    Pattern out;
    t.exportPattern(out);
    CHECK(out.count == 4 && out.events[0].tick == 0);
    CHECK(out.events[1].tick == kQuarter / 2 && out.events[1].pad == 2);
    CHECK(out.events[2].tick == kQuarter / 2 && out.events[2].pad == 3);
    CHECK(out.events[3].tick == kQuarter && out.events[3].pad == 1);
    t.record();
    advance(t, loop);
    t.hit(4);
    CHECK(t.isPlaying() && !t.isRecording() && t.eventCount() == 4);

    t.setContinuous(false);
    t.record();
    advance(t, loop - kBeat / 2 - 1);
    t.setContinuous(true); // Keep recording across the imminent boundary.
    advance(t, 2);
    CHECK(t.isRecording());
    t.setContinuous(false); // Finish this pass before stopping.
    t.hit(5);
    advance(t, loop - 2);
    CHECK(t.isRecording() && t.eventCount() == 5);
    advance(t, 1);
    CHECK(!t.isRecording() && t.isPlaying());

    t.setContinuous(true);
    CHECK(!t.isRecording());
    t.record();
    t.stop();
    CHECK(!t.isPlaying() && !t.isRecording());
    t.record();
    advance(t, loop);
    CHECK(t.isRecording()); // Stop preserves the mode.
    t.play();
    CHECK(t.isPlaying() && !t.isRecording());
    t.record();
    t.setLoop(1, 4, 4);
    CHECK(!t.isPlaying() && !t.isRecording());
    t.clear();
}

void boundaries(Mixer& mixer) {
    Transport t(kRate, mixer);
    t.setLoop(1, 4, 4);
    Pattern p;
    p.count = 1;
    p.events[0] = {4 * kQuarter - 1, 24};
    t.importPattern(p);
    t.play();
    advance(t, kBar - 2);
    float seam[8];
    t.render(seam, 4);
    CHECK(seam[0] == 0 && seam[2] > 0 && seam[4] > 0 && seam[6] == 0);
    CHECK(t.takeFlashes() == (1u << 24));

    p.events[0].tick = 0;
    t.setLoop(3, 7, 8);
    t.importPattern(p);
    t.setBpm(137);
    t.play();
    int total = 0;
    for (int pass = 0; pass <= 40; ++pass) {
        const int at = static_cast<int>((pass * 21LL * kRate * 30 + 136) / 137);
        advance(t, at - total);
        CHECK(!t.takeFlashes()); // No early hits, even after 40 fractional wraps.
        advance(t, 1);
        CHECK(t.takeFlashes() == (1u << 24));
        total = at + 1;
    }
    t.clear();
}

void tempoAndClick(Mixer& mixer) {
    Transport t(kRate, mixer);
    t.setLoop(1, 4, 4);
    t.setMetronome(true);
    t.play();
    std::vector<float> output(2 * kBeat);
    t.render(output.data(), kBeat);
    CHECK(output[0] > 0 && output[1] == output[0] && output.back() == 0);
    CHECK(t.progress() == 0.25f && !t.eventCount());
    const float downbeat = output[0];
    t.setBpm(60);
    CHECK(t.progress() == 0.25f && t.loopFrames() == 2 * kBar);
    t.render(output.data(), 1);
    CHECK(output[0] > 0 && output[0] < downbeat);
    t.setMetronome(false);
    t.render(output.data(), 1);
    CHECK(output[0] == 0);
    advance(t, 6 * kBeat - 2);
    CHECK(t.progress() == 0);
    t.clear();
}

void meterClicks(Mixer& mixer) {
    Transport t(kRate, mixer);
    t.setMetronome(true);
    auto verify = [&](int bars, int beats, int denominator) {
        t.setLoop(bars, beats, denominator);
        CHECK(!t.isPlaying() && t.progress() == 0);
        t.play();
        const int interval = 4 * kBeat / denominator;
        std::vector<float> output(2 * interval);
        float downbeat = 0;
        for (int i = 0; i < bars * beats; ++i) {
            t.render(output.data(), interval);
            if (i == 0) downbeat = output[0];
            CHECK(output[0] > 0);
            CHECK(i % beats == 0 ? output[0] == downbeat : output[0] < downbeat);
            CHECK(std::all_of(output.begin() + 2 * (kRate / 80), output.end(),
                              [](float sample) { return sample == 0; }));
        }
        CHECK(t.progress() == 0);
    };
    verify(3, 3, 4);
    verify(3, 6, 8); // Same duration, different click spacing.
    verify(6, 3, 8); // Same duration and spacing, different downbeats.
    verify(2, 5, 2);
    verify(5, 7, 16);
    verify(1, 1, 16);
    t.clear();
}

void changeRecordedLoop(Mixer& mixer) {
    Transport t(kRate, mixer);
    t.setLoop(3, 5, 16);
    CHECK(t.loopFrames() == 15 * kBeat / 4);
    t.record();
    t.hit(24);
    advance(t, 3 * kBeat - 1);
    t.hit(1);
    advance(t, 1);
    t.hit(2);
    advance(t, 3 * kBeat / 4 - 1);
    CHECK(t.isRecording());
    advance(t, 1);
    CHECK(!t.isRecording() && t.isPlaying() && !t.progress());
    t.setLoop(3, 5, 16);
    CHECK(t.isPlaying()); // Reapplying the same settings is a no-op.

    Pattern before, after;
    t.exportPattern(before);
    CHECK(before.count == 3 && before.events[2].tick == 3 * kQuarter);
    t.setLoop(1, 3, 4);
    CHECK(!t.isPlaying() && !t.progress() && t.eventCount() == 2);
    t.setLoop(3, 7, 8);
    t.exportPattern(after);
    CHECK(after.count == 2 && after.events[0].tick == 0);
    CHECK(after.events[1].tick == before.events[1].tick);
    CHECK(after.events[1].pad == 1);
    t.toggleStep(5, 41); // Last valid sixteenth in three 7/8 bars.
    t.toggleStep(6, 42);
    t.exportPattern(after);
    CHECK(after.count == 3 && after.events[2].tick == 41 * Pattern::kTicksPerStep);
    t.clear();
}

void loopLimits(Mixer& mixer) {
    Transport t(kRate, mixer);
    for (int bars = 1; bars <= 32; ++bars) {
        for (int beats = 1; beats <= 16; ++beats) {
            for (int denominator : {2, 4, 8, 16}) {
                t.setLoop(bars, beats, denominator);
                CHECK(t.loopFrames() == bars * beats * 4 * kBeat / denominator);
            }
        }
    }
    t.setLoop(32, 16, 2);
    t.setBpm(50);
    CHECK(t.loopFrames() == 58982400);
    t.toggleStep(24, 4095);
    t.toggleStep(24, 4096);
    Pattern p;
    t.exportPattern(p);
    CHECK(p.count == 1 && p.events[0].tick == 1023750000u);
    t.play();
    t.setLoop(0, 4, 4);
    t.setLoop(33, 4, 4);
    t.setLoop(1, 0, 4);
    t.setLoop(1, 17, 4);
    for (int denominator : {0, 1, 3, 6, 32}) t.setLoop(1, 4, denominator);
    CHECK(t.isPlaying() && t.eventCount() == 1 && t.loopFrames() == 58982400);
    t.clear();
}

void editDuringPlayback(Mixer& mixer) {
    Transport t(kRate, mixer);
    t.setLoop(1, 4, 4);
    Pattern p;
    p.count = 4;
    p.events[0] = {0, 0};
    p.events[1] = {Pattern::kTicksPerStep / 2 - 1, 0};
    p.events[2] = {Pattern::kTicksPerStep / 2, 0};
    p.events[3] = {4 * kQuarter - 1, 0};
    t.importPattern(p);
    t.toggleStep(0, 0);
    CHECK(t.eventCount() == 1); // The near-end hit also maps to step zero.
    t.toggleStep(0, 1);
    t.toggleStep(0, -1);
    t.toggleStep(0, 16);
    t.toggleStep(25, 0);
    CHECK(!t.eventCount());
    t.toggleStep(0, 0);
    t.toggleStep(1, 4);
    t.play();
    advance(t, kBeat);
    CHECK(t.takeFlashes() == 1);
    t.toggleStep(0, 0); // Delete a past hit.
    t.toggleStep(2, 1); // Insert a past hit.
    t.toggleStep(3, 4); // Insert at the playhead.
    t.toggleStep(4, 8); // Insert a future hit.
    CHECK(t.progress() == 0.25f && t.isPlaying());
    advance(t, kBeat);
    CHECK(t.takeFlashes() == ((1u << 1) | (1u << 3)));
    advance(t, kBeat * 2);
    CHECK(t.takeFlashes() == (1u << 4));
    advance(t, kBeat);
    CHECK(t.takeFlashes() == (1u << 2));
    t.clear();
}

void limits(Mixer& mixer) {
    Transport t(kRate, mixer);
    t.setLoop(8, 4, 4);
    t.setBpm(0);
    CHECK(t.loopFrames() == 32 * kRate * 60 / 50);
    t.setBpm(250);
    CHECK(t.loopFrames() == (32 * kRate * 60 + 219) / 220);
    Pattern p;
    p.count = 4;
    p.events[0] = {0, 25};
    p.events[1] = {kQuarter * 32, 0};
    p.events[2] = {kQuarter * 31, 0};
    p.events[3] = {kQuarter, 0}; // Malformed out-of-order input.
    t.importPattern(p);
    CHECK(t.eventCount() == 1);
    t.setLoop(4, 4, 4);
    CHECK(!t.eventCount());
    for (bool continuous : {false, true}) {
        t.setContinuous(continuous);
        t.record();
        for (int i = 0; i < Pattern::kMaxEvents + 1; ++i) t.hit(24);
        CHECK(t.isFull() && !t.isRecording() && t.eventCount() == Pattern::kMaxEvents);
        t.record();
        advance(t, t.loopFrames());
        CHECK(t.isPlaying() && !t.isRecording());
        t.toggleStep(0, 1);
        CHECK(t.eventCount() == Pattern::kMaxEvents);
        t.toggleStep(24, 0);
        CHECK(!t.eventCount());
        t.clear();
    }
}
} // namespace

int main() {
    Mixer mixer(kRate);
    const float pulse[] = {0.25f, 0.125f};
    CHECK(mixer.setSample(24, pulse, 2, kRate));
    firstTakeAndOverdub(mixer);
    recordToLoopEnd(mixer);
    continuousRecording(mixer);
    boundaries(mixer);
    tempoAndClick(mixer);
    meterClicks(mixer);
    changeRecordedLoop(mixer);
    loopLimits(mixer);
    editDuringPlayback(mixer);
    limits(mixer);
    std::puts("Transport tests passed");
    return 0;
}
