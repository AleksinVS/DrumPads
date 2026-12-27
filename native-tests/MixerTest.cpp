// c++ -std=c++17 -O2 -Iapp/src/main/cpp app/src/main/cpp/Mixer.cpp native-tests/MixerTest.cpp -o mixer-test
#include "Mixer.h"

#include <algorithm>
#include <array>
#include <cassert>
#include <cmath>
#include <cstdio>
#include <limits>
#include <vector>

namespace {
using pads::Mixer;

bool silent(const std::vector<float>& audio) {
    return std::all_of(audio.begin(), audio.end(), [](float x) { return x == 0; });
}

void checkBank(int rate) {
    Mixer mix(rate);
    std::vector<float> out(rate * 4);
    std::vector<std::vector<float>> onsets;
    for (int kit = 0; kit < Mixer::kKits; ++kit) {
        for (int pad = 0; pad < Mixer::kPads; ++pad) {
            mix.hit(pad, kit, 1, 0, 0);
            mix.render(out.data(), 2 * rate);
            const auto peak = std::max_element(out.begin(), out.end(),
                [](float x, float y) { return std::abs(x) < std::abs(y); });
            assert(std::abs(*peak) > .3f && std::abs(*peak) < .75f);
            for (int i = 0; i < 2 * rate; ++i) {
                assert(std::isfinite(out[i * 2]) && out[i * 2] == out[i * 2 + 1]);
            }
            const std::vector<float> start(out.begin(), out.begin() + rate / 100);
            assert(!silent(start)); // Audible onset within the first 5 ms
            assert(std::find(onsets.begin(), onsets.end(), start) == onsets.end());
            onsets.push_back(start);
            mix.render(out.data(), 2 * rate);
            assert(silent(out)); // Natural tail ends without a new hit
        }
    }

    // Choking a sustained hat must fade it even across irregular callback boundaries.
    mix.hit(3, 0, 1, -1, 0);
    mix.render(out.data(), rate / 100);
    mix.hit(2, 0, 1, 1, 0);
    mix.render(out.data(), rate / 1000);
    mix.render(out.data(), rate / 50);
    for (int i = rate / 250; i < rate / 50; ++i) assert(out[i * 2] == 0);

    for (int n = 0; n < 3 * Mixer::kVoices; ++n) mix.hit(0, 0, 2, 0, 0);
    mix.render(out.data(), 2 * rate);
    for (float x : out) assert(std::isfinite(x) && std::abs(x) <= 1);
}

void checkImport() {
    Mixer mix(48000);
    std::array<float, 4> ramp{.25f, .5f, .75f, .5f};
    assert(mix.setSample(1, ramp.data(), 4, 24000));
    ramp[0] = std::numeric_limits<float>::quiet_NaN();
    assert(!mix.setSample(1, ramp.data(), 4, 48000));
    assert(!mix.setSample(25, ramp.data(), 4, 48000));
    assert(!mix.setSample(1, nullptr, 4, 48000));
    assert(!mix.setSample(1, ramp.data(), 4, 0));
    assert(!mix.setSample(1, ramp.data(), 48000 * 31, 48000));
    std::vector<float> out(20);
    mix.hit(1, 1, 1, -1, 0);
    mix.render(out.data(), 3);
    mix.render(out.data() + 6, 7);
    assert((out == std::vector<float>{.25f,0,.375f,0,.5f,0,.625f,0,.75f,0,.625f,0,.5f,0,.25f,0,0,0,0,0}));

    mix.hit(1, 2, .5f, 1, 12); // Octave up restores the original rate
    mix.hit(1, 0, 1, -1, 12);
    mix.render(out.data(), 10);
    assert((out == std::vector<float>{.25f,.125f,.5f,.25f,.75f,.375f,.5f,.25f,0,0,0,0,0,0,0,0,0,0,0,0}));
    mix.hit(1, 0, 1, 0, 0);
    assert(mix.setSample(1, nullptr, 0, 0));
    mix.render(out.data(), 10);
    assert(silent(out)); // Invalidated voices were stopped
    mix.hit(1, 0, 1, 0, 0);
    mix.render(out.data(), 10);
    assert(!silent(out));
    mix.reset();
    mix.hit(-1, 0, 1, 0, 0);
    mix.hit(1, 3, 1, 0, 0);
    mix.hit(1, 0, 1, 0, ramp[0]);
    mix.hit(1, 0, 1, ramp[0], 0);
    mix.hit(1, 0, ramp[0], 0, 0);
    mix.render(out.data(), 10);
    assert(silent(out));
}
} // namespace

int main() {
    checkBank(44100);
    checkBank(48000);
    checkImport();
    std::puts("Mixer: all tests passed");
}
