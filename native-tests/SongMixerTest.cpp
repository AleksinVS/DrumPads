#include "SongMixer.h"

#include <algorithm>
#include <array>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <vector>

namespace {
using pads::SongMixer;

bool silent(const std::vector<float>& audio) {
    return std::all_of(audio.begin(), audio.end(), [](float v) { return v == 0; });
}

void checkTracks(SongMixer& s) {
    const float impulse = .25f;
    assert(s.sample(0, SongMixer::kRate, &impulse, 1));
    std::vector<float> output(64, 1.f);
    s.hit(-1, 0, 0, 1, 0, 0);
    s.hit(16, 0, 0, 1, 0, 0);
    s.render(output.data(), 32);
    assert(silent(output));

    s.mix(0, .5f, -1, 0, 0);
    s.mix(15, 2, 1, 0, 0);
    s.hit(0, 0, 2, 1, 0, 0);
    s.hit(15, 0, 1, 1, 0, 0);
    s.render(output.data(), 32);
    assert(std::abs(output[0] - .125f) < 1e-6f && std::abs(output[1] - .5f) < 1e-6f);
    s.render(output.data(), 32);
    assert(silent(output));

    // Neither voice stealing nor closed hats on track 1 may choke track 0.
    std::array<float, 4096> sustain;
    sustain.fill(.25f);
    assert(s.sample(3, SongMixer::kRate, sustain.data(), sustain.size()));
    assert(s.sample(2, SongMixer::kRate, &impulse, 1));
    s.mix(0, 1, 0, 0, 0);
    s.hit(0, 3, 0, 1, -1, 0);
    s.hit(1, 3, 0, 1, 1, 0);
    s.hit(1, 2, 0, 1, 1, 0);
    output.resize(2048);
    s.render(output.data(), 1024);
    assert(output[0] == .25f && output[1] > .25f);
    assert(output[2046] == .25f && output[2047] == 0);
    for (int i = 0; i < 80; ++i) s.hit(1, 0, 0, 2, 1, 0);
    s.render(output.data(), 1024);
    assert(output[0] == .25f && output[1] > .75f && output[1] <= 1.f);
    assert(output[2046] == .25f);

    // Replacing an imported sample safely invalidates voices on every track.
    s.hit(15, 3, 0, 1, 1, 0);
    assert(s.sample(3, SongMixer::kRate, &impulse, 1));
    s.render(output.data(), 1024);
    assert(silent(output));
    s.reset();
}

void checkSends(SongMixer& s) {
    constexpr int frames = SongMixer::kRate;
    std::vector<float> output(2 * frames), split(2 * frames);
    s.mix(2, 1, 0, 1, 0);
    s.hit(2, 0, 0, 1, -1, 0);
    s.render(output.data(), frames);
    assert(output[0] == .25f && output[1] == 0);
    assert(output[2 * 13200] > 0 && output[2 * 13200 + 1] == 0);
    assert(output[2 * 26400 + 1] > 0); // Opposite-side return.
    s.reset();
    s.render(split.data(), frames);
    assert(silent(split)); // Feedback tails completely cleared.

    s.mix(3, 1, 0, 0, 1);
    s.hit(3, 0, 0, 1, -1, 0);
    s.render(output.data(), frames);
    assert(output[2 * 743] > 0 && output[2 * 911 + 1] > 0);
    s.reset();
    // Muted tracks do not feed either send.
    s.mix(4, 0, 0, 1, 1);
    s.hit(4, 0, 0, 1, 1, 0);
    s.render(output.data(), frames);
    assert(silent(output));

    // Arbitrary event boundaries and 4096-frame export blocks must match.
    const auto start = [&] {
        s.reset();
        s.hit(2, 0, 0, 1, -1, 0);
        s.hit(3, 0, 0, 1, 1, 0);
    };
    start();
    s.render(output.data(), frames);
    start();
    for (int pos = 0; pos < frames;) {
        const int n = std::min(frames - pos, pos % 2 ? 4096 : 253);
        s.render(split.data() + pos * 2, n);
        pos += n;
    }
    assert(output == split && output[2 * 13200] != 0 && output[2 * 743] != 0);
    for (float sample : output) assert(std::isfinite(sample) && std::abs(sample) <= 1.f);
}
} // namespace

int main() {
    SongMixer s;
    checkTracks(s);
    checkSends(s);
    std::puts("SongMixer tests passed");
    return 0;
}
