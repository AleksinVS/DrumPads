#include "Mixer.h"
#include "Transport.h"

#include <jni.h>
#include <oboe/Oboe.h>
#include <algorithm>
#include <atomic>
#include <memory>

namespace {
using namespace pads;
using namespace oboe;

// Commands have a single producer (main thread) and consumer (Oboe callback).
struct Command {
    int op, arg;
    float a, b, c;
};
enum Action { Hit, Play, Stop, Record, Clear, Tempo, Loop, Click, Kit, Pad, Step, StopPreview, Continuous, LoadTemplate };

struct TemplateSlot {
    Pattern pattern;
    int bpm, bars, numerator, denominator;
    bool preview;
};

struct Processor {
    explicit Processor(int rate) : mixer(rate), transport(rate, mixer), preview(rate, mixer) {}
    Mixer mixer;
    Transport transport;
    // Both transports use the same voices and samples. Only one runs at a time.
    // The preview has its own clock and notes; it never receives the click command.
    Transport preview;

    void setKit(int kit) noexcept {
        transport.setKit(kit);
        preview.setKit(kit);
    }

    void setPad(int index, float gain, float pan, float pitch) noexcept {
        transport.setPad(index, gain, pan, pitch);
        preview.setPad(index, gain, pan, pitch);
    }

    void stopPreview() noexcept {
        if (preview.isPlaying()) preview.stop();
    }

    void load(const TemplateSlot& slot) noexcept {
        if (slot.preview) transport.stop();
        else stopPreview();
        auto& player = slot.preview ? preview : transport;
        player.setBpm(slot.bpm);
        player.setLoop(slot.bars, slot.numerator, slot.denominator);
        player.importPattern(slot.pattern); // Always rewinds, even for an identical meter.
        if (slot.preview) player.play();
    }
};

struct Renderer final : AudioStreamDataCallback, AudioStreamErrorCallback {
    std::unique_ptr<Processor> processor;

    static constexpr unsigned mask = 255;
    Command queue[mask + 1]{};
    std::atomic<unsigned> head{0}, tail{0};
    std::atomic<int> flags{0}, position{0}, flashes{0};
    std::atomic<bool> disconnected{false};

    // The command queue publishes filled slots in FIFO order. Only the producer
    // updates templateHead. Release a slot after the audio thread copies its hits.
    static constexpr int slotCount = 4;
    TemplateSlot templates[slotCount];
    int templateHead = 0;
    std::atomic<int> templateTail{0};

    // Each side owns a pattern slot. The third is a mailbox for the most
    // recent complete snapshot, so the callback never waits on the UI.
    Pattern snapshots[3];
    int writer = 0, reader = 1;
    static constexpr int dirty = 4;
    std::atomic<int> mailbox{2};
    int publishedCount = -1;

    bool push(Command command) {
        const auto i = head.load(std::memory_order_relaxed);
        const auto next = (i + 1) & mask;
        if (next == tail.load(std::memory_order_acquire)) return false;
        queue[i] = command;
        head.store(next, std::memory_order_release);
        return true;
    }

    void consume() noexcept {
        auto& transport = processor->transport;
        auto i = tail.load(std::memory_order_relaxed);
        const auto stop = head.load(std::memory_order_acquire);
        while (i != stop) {
            const auto &cmd = queue[i];
            switch (cmd.op) {
                case Hit: transport.hit(cmd.arg); break;
                case Play: processor->stopPreview(); transport.play(); break;
                case Stop: processor->stopPreview(); transport.stop(); break;
                case Record: processor->stopPreview(); transport.record(); break;
                case Clear: processor->stopPreview(); transport.clear(); publishedCount = -1; break;
                case Tempo: transport.setBpm(cmd.arg); break;
                case Loop:
                    processor->stopPreview();
                    transport.setLoop(cmd.arg, static_cast<int>(cmd.a), static_cast<int>(cmd.b));
                    publishedCount = -1;
                    break;
                case Click: transport.setMetronome(cmd.arg != 0); break;
                case Kit: processor->setKit(cmd.arg); break;
                case Pad: processor->setPad(cmd.arg, cmd.a, cmd.b, cmd.c); break;
                case Step: transport.toggleStep(cmd.arg, static_cast<int>(cmd.a)); publishedCount = -1; break;
                case StopPreview: processor->stopPreview(); break;
                case Continuous: transport.setContinuous(cmd.arg != 0); break;
                case LoadTemplate:
                    processor->load(templates[cmd.arg]);
                    if (!templates[cmd.arg].preview) publishedCount = -1;
                    templateTail.store((cmd.arg + 1) % slotCount, std::memory_order_release);
                    break;
            }
            i = (i + 1) & mask;
        }
        tail.store(i, std::memory_order_release);
    }

    void publishPattern() noexcept {
        auto& transport = processor->transport;
        const int count = transport.eventCount();
        if (publishedCount != count) {
            transport.exportPattern(snapshots[writer]);
            writer = mailbox.exchange(writer | dirty, std::memory_order_acq_rel) & ~dirty;
            publishedCount = count;
        }
    }

    DataCallbackResult onAudioReady(AudioStream*, void* data, int32_t frames) override {
        auto& transport = processor->transport;
        consume();
        const bool previewing = processor->preview.isPlaying();
        auto& player = previewing ? processor->preview : transport;
        player.render(static_cast<float*>(data), frames);
        // Never publish preview data as the editable/recorded session.
        publishPattern();
        position.store(static_cast<int>(transport.progress() * 100000));
        flags.store(transport.isPlaying() | (transport.isRecording() << 1) |
                    (transport.isArmed() << 2) | (transport.isFull() << 3) | (previewing << 4));
        flashes.fetch_or(static_cast<int>(player.takeFlashes()));
        return DataCallbackResult::Continue;
    }
    void onErrorAfterClose(AudioStream*, Result) override {
        disconnected.store(true);
    }
};

// The control thread opens/closes streams and loads PCM. Neither operation
// overlaps with Kotlin's access to the same handle. Oboe owns its callbacks.
struct Engine {
    std::shared_ptr<AudioStream> stream;
    std::shared_ptr<Renderer> audio;
    int sampleRate = 48000;
    int bufferFrames = 0;
    bool lowLatency = false;

    bool open(SharingMode mode) {
        AudioStreamBuilder builder;
        builder.setSharingMode(mode)
            ->setDirection(Direction::Output)
            ->setPerformanceMode(PerformanceMode::LowLatency)
            ->setFormat(AudioFormat::Float)
            ->setFormatConversionAllowed(true)
            ->setChannelCount(2)
            ->setChannelConversionAllowed(true)
            ->setDataCallback(audio)
            ->setErrorCallback(audio);
        if (builder.openStream(stream) != Result::OK) return false;
        sampleRate = stream->getSampleRate();
        stream->setBufferSizeInFrames(2 * stream->getFramesPerBurst());
        bufferFrames = stream->getBufferSizeInFrames();
        lowLatency = stream->getPerformanceMode() == PerformanceMode::LowLatency;
        return true;
    }
    ~Engine() {
        if (stream && !audio->disconnected.load()) stream->close();
    }
};

Engine* get(jlong id) { return reinterpret_cast<Engine*>(id); }

// Keep the low five bits for the pad. Long loops need more than 27 tick bits.
jlongArray encode(JNIEnv* env, const Pattern& pattern) {
    std::array<jlong, Pattern::kMaxEvents> data;
    for (int i = 0; i < pattern.count; ++i) {
        const auto& e = pattern.events[i];
        data[i] = (static_cast<jlong>(e.tick) << 5) | e.pad;
    }
    auto result = env->NewLongArray(pattern.count);
    if (result) env->SetLongArrayRegion(result, 0, pattern.count, data.data());
    return result;
}
} // namespace

#define JNI_FN(name) Java_dev_drumpads_Native_##name
extern "C" {

JNIEXPORT jlong JNICALL JNI_FN(create)(JNIEnv* env, jobject, jboolean offline,
        jint bpm, jint bars, jint numerator, jint denominator, jint kit, jboolean click,
        jfloatArray params, jlongArray notes) {
    auto engine = std::make_unique<Engine>();
    engine->audio = std::make_shared<Renderer>();
    if (!offline && !engine->open(SharingMode::Exclusive) && !engine->open(SharingMode::Shared)) return 0;
    auto& audio = *engine->audio;
    audio.processor = std::make_unique<Processor>(engine->sampleRate);
    auto& player = audio.processor->transport;
    player.setBpm(bpm);
    player.setLoop(bars, numerator, denominator);
    audio.processor->setKit(kit);
    player.setMetronome(click && !offline);
    std::array<float, Mixer::kPads * 3> levels{};
    env->GetFloatArrayRegion(params, 0, levels.size(), levels.data());
    for (int i = 0; i < Mixer::kPads; ++i) {
        audio.processor->setPad(i, levels[3*i], levels[3*i+1], levels[3*i+2]);
    }
    Pattern pattern;
    pattern.count = std::min(Pattern::kMaxEvents, static_cast<int>(env->GetArrayLength(notes)));
    std::array<jlong, Pattern::kMaxEvents> data;
    env->GetLongArrayRegion(notes, 0, pattern.count, data.data());
    for (int i = 0; i < pattern.count; ++i) {
        pattern.events[i] = {static_cast<uint32_t>(data[i] >> 5), static_cast<int>(data[i] & 31)};
    }
    player.importPattern(pattern);
    // The editor must know which notes would be trimmed even if the device
    // hasn't requested its first block of audio yet.
    if (!offline) audio.publishPattern();
    return reinterpret_cast<jlong>(engine.release());
}

JNIEXPORT jboolean JNICALL JNI_FN(sample)(JNIEnv* env, jobject, jlong id, jint pad,
                                          jint rate, jfloatArray data) {
    auto* samples = env->GetFloatArrayElements(data, nullptr);
    if (!samples) return false;
    bool ok = get(id)->audio->processor->mixer.setSample(pad, samples, env->GetArrayLength(data), rate);
    env->ReleaseFloatArrayElements(data, samples, JNI_ABORT);
    return ok;
}

JNIEXPORT jint JNICALL JNI_FN(start)(JNIEnv*, jobject, jlong id) {
    auto& engine = *get(id);
    if (engine.stream) return engine.stream->requestStart() == Result::OK ? engine.sampleRate : 0;
    engine.audio->processor->transport.play();
    return engine.audio->processor->transport.loopFrames();
}

JNIEXPORT void JNICALL JNI_FN(render)(JNIEnv* env, jobject, jlong id, jfloatArray output, jint frames) {
    auto* buffer = env->GetFloatArrayElements(output, nullptr);
    if (!buffer) return;
    get(id)->audio->onAudioReady(nullptr, buffer, std::min(frames, env->GetArrayLength(output)/2));
    env->ReleaseFloatArrayElements(output, buffer, 0);
}

JNIEXPORT jboolean JNICALL JNI_FN(send)(JNIEnv*, jobject, jlong id, jint op,
                                       jint arg, jfloat a, jfloat b, jfloat c) {
    if (op < Hit || op > Continuous) return false; // LoadTemplate is internal.
    return get(id)->audio->push({op, arg, a, b, c});
}

JNIEXPORT jboolean JNICALL JNI_FN(template)(JNIEnv* env, jobject, jlong id, jint bpm,
        jint bars, jint numerator, jint denominator, jlongArray notes, jboolean preview) {
    if (!id || !notes || bpm < 50 || bpm > 220 || bars < 1 || bars > 32 ||
        numerator < 1 || numerator > 16 ||
        (denominator != 2 && denominator != 4 && denominator != 8 && denominator != 16)) return false;
    const int count = env->GetArrayLength(notes);
    if (count < 1 || count > Pattern::kMaxEvents) return false;

    auto& audio = *get(id)->audio;
    const int index = audio.templateHead;
    const int next = (index + 1) % Renderer::slotCount;
    if (next == audio.templateTail.load(std::memory_order_acquire)) return false;
    auto& slot = audio.templates[index];
    std::array<jlong, Pattern::kMaxEvents> data;
    env->GetLongArrayRegion(notes, 0, count, data.data());
    if (env->ExceptionCheck()) return false;
    const uint32_t end = bars * numerator * (4 * Pattern::kTicksPerQuarter / denominator);
    for (int i = 0; i < count; ++i) {
        const auto tick = static_cast<uint64_t>(data[i]) >> 5;
        const int pad = static_cast<int>(data[i] & 31);
        if (tick >= end || pad >= Mixer::kPads || (i && tick < slot.pattern.events[i-1].tick)) return false;
        slot.pattern.events[i] = {static_cast<uint32_t>(tick), pad};
    }
    slot.pattern.count = count;
    slot.bpm = bpm;
    slot.bars = bars;
    slot.numerator = numerator;
    slot.denominator = denominator;
    slot.preview = preview;
    if (!audio.push({LoadTemplate, index, 0, 0, 0})) return false;
    audio.templateHead = next;
    return true;
}

JNIEXPORT jlongArray JNICALL JNI_FN(poll)(JNIEnv* env, jobject, jlong id, jintArray status) {
    auto& engine = *get(id);
    auto& audio = *engine.audio;
    const jint data[]{audio.flags.load(), audio.position.load(), audio.flashes.exchange(0),
                     audio.disconnected.load(), engine.bufferFrames, engine.lowLatency};
    env->SetIntArrayRegion(status, 0, 6, data);
    if ((audio.mailbox.load(std::memory_order_acquire) & Renderer::dirty) == 0) return nullptr;
    audio.reader = audio.mailbox.exchange(audio.reader, std::memory_order_acq_rel) & ~Renderer::dirty;
    return encode(env, audio.snapshots[audio.reader]);
}

JNIEXPORT jlongArray JNICALL JNI_FN(close)(JNIEnv* env, jobject, jlong id) {
    std::unique_ptr<Engine> engine(get(id));
    auto audio = engine->audio;
    engine.reset();
    audio->consume();
    Pattern last;
    audio->processor->transport.exportPattern(last);
    return encode(env, last);
}
}
