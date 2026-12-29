#include <jni.h>

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

#include "signalsmith-stretch/signalsmith-stretch.h"

namespace {

struct Stretcher {
    signalsmith::stretch::SignalsmithStretch<float> stretch;
    int channels = 0;
    std::vector<std::vector<float>> input;
    std::vector<std::vector<float>> output;

    void resize(int inputFrames, int outputFrames) {
        for (int c = 0; c < channels; ++c) {
            input[c].assign(static_cast<size_t>(inputFrames), 0.0f);
            output[c].assign(static_cast<size_t>(outputFrames), 0.0f);
        }
    }

    void write(int16_t *target, int frames) const {
        for (int i = 0; i < frames; ++i) {
            for (int c = 0; c < channels; ++c) {
                float value = output[c][i];
                float magnitude = std::fabs(value);
                if (magnitude > 0.95f) {
                    value = std::copysign(0.95f + 0.05f * std::tanh((magnitude - 0.95f) / 0.05f), value);
                }
                long sample = std::lround(value * 32767.0f);
                target[i * channels + c] = static_cast<int16_t>(std::max(-32768L, std::min(32767L, sample)));
            }
        }
    }
};

Stretcher *fromHandle(jlong handle) {
    return reinterpret_cast<Stretcher *>(handle);
}

}

extern "C" JNIEXPORT jlong JNICALL
Java_com_leaf_osuradio_audio_NativeStretch_create(JNIEnv *, jobject, jint channels, jint sampleRate, jfloat pitch) {
    auto *stretcher = new Stretcher();
    stretcher->channels = channels;
    stretcher->input.resize(static_cast<size_t>(channels));
    stretcher->output.resize(static_cast<size_t>(channels));
    stretcher->stretch.presetDefault(channels, static_cast<float>(sampleRate));
    stretcher->stretch.setTransposeFactor(pitch, 8000.0f / static_cast<float>(sampleRate));
    return reinterpret_cast<jlong>(stretcher);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_leaf_osuradio_audio_NativeStretch_inputLatency(JNIEnv *, jobject, jlong handle) {
    return fromHandle(handle)->stretch.inputLatency();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_leaf_osuradio_audio_NativeStretch_outputLatency(JNIEnv *, jobject, jlong handle) {
    return fromHandle(handle)->stretch.outputLatency();
}

extern "C" JNIEXPORT void JNICALL
Java_com_leaf_osuradio_audio_NativeStretch_process(
        JNIEnv *env, jobject, jlong handle,
        jobject inputBuffer, jint inputOffset, jint inputFrames,
        jobject outputBuffer, jint outputOffset, jint outputFrames) {
    Stretcher *stretcher = fromHandle(handle);
    stretcher->resize(inputFrames, outputFrames);
    if (inputBuffer != nullptr) {
        auto *base = static_cast<uint8_t *>(env->GetDirectBufferAddress(inputBuffer));
        auto *source = reinterpret_cast<const int16_t *>(base + inputOffset);
        for (int i = 0; i < inputFrames; ++i) {
            for (int c = 0; c < stretcher->channels; ++c) {
                stretcher->input[c][i] = source[i * stretcher->channels + c] / 32768.0f;
            }
        }
    }
    stretcher->stretch.process(stretcher->input, inputFrames, stretcher->output, outputFrames);
    auto *base = static_cast<uint8_t *>(env->GetDirectBufferAddress(outputBuffer));
    stretcher->write(reinterpret_cast<int16_t *>(base + outputOffset), outputFrames);
}

extern "C" JNIEXPORT void JNICALL
Java_com_leaf_osuradio_audio_NativeStretch_flush(
        JNIEnv *env, jobject, jlong handle, jobject outputBuffer, jint outputOffset, jint outputFrames) {
    Stretcher *stretcher = fromHandle(handle);
    stretcher->resize(0, outputFrames);
    stretcher->stretch.flush(stretcher->output, outputFrames);
    auto *base = static_cast<uint8_t *>(env->GetDirectBufferAddress(outputBuffer));
    stretcher->write(reinterpret_cast<int16_t *>(base + outputOffset), outputFrames);
}

extern "C" JNIEXPORT void JNICALL
Java_com_leaf_osuradio_audio_NativeStretch_destroy(JNIEnv *, jobject, jlong handle) {
    delete fromHandle(handle);
}
