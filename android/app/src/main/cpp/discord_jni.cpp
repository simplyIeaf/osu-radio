#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"

#include <jni.h>

#include <cstdint>
#include <memory>
#include <string>

namespace {

std::unique_ptr<discordpp::Client> client;
int status = 0;
int generation = 0;

std::string toString(JNIEnv *env, jbyteArray bytes) {
    const jsize length = env->GetArrayLength(bytes);
    std::string value(static_cast<size_t>(length), '\0');
    env->GetByteArrayRegion(bytes, 0, length, reinterpret_cast<jbyte *>(&value[0]));
    return value;
}

}

extern "C" JNIEXPORT void JNICALL
Java_com_leaf_osuradio_discord_NativeDiscord_create(JNIEnv *, jobject, jlong applicationId) {
    if (!client) {
        client = std::make_unique<discordpp::Client>();
    }
    client->SetApplicationId(static_cast<uint64_t>(applicationId));
}

extern "C" JNIEXPORT void JNICALL
Java_com_leaf_osuradio_discord_NativeDiscord_update(
        JNIEnv *env, jobject, jbyteArray name, jbyteArray details, jbyteArray state,
        jlong startMs, jlong endMs, jbyteArray largeImage) {
    if (!client) {
        return;
    }
    discordpp::Activity activity;
    activity.SetType(discordpp::ActivityTypes::Listening);
    activity.SetName(toString(env, name));
    activity.SetDetails(toString(env, details));
    activity.SetState(toString(env, state));

    discordpp::ActivityTimestamps timestamps;
    timestamps.SetStart(static_cast<uint64_t>(startMs));
    if (endMs > 0) {
        timestamps.SetEnd(static_cast<uint64_t>(endMs));
    }
    activity.SetTimestamps(timestamps);

    if (largeImage != nullptr) {
        discordpp::ActivityAssets assets;
        assets.SetLargeImage(toString(env, largeImage));
        activity.SetAssets(assets);
    }

    discordpp::ActivityButton button;
    button.SetLabel("GitHub");
    button.SetUrl("https://github.com/simplyIeaf/osu-radio");
    activity.AddButton(button);

    const int request = ++generation;
    status = 0;
    client->UpdateRichPresence(activity, [request](discordpp::ClientResult result) {
        if (request == generation) {
            status = result.Successful() ? 1 : -1;
        }
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_leaf_osuradio_discord_NativeDiscord_clear(JNIEnv *, jobject) {
    ++generation;
    status = 0;
    if (client) {
        client->ClearRichPresence();
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_leaf_osuradio_discord_NativeDiscord_runCallbacks(JNIEnv *, jobject) {
    discordpp::RunCallbacks();
    const int result = status;
    status = 0;
    return result;
}

extern "C" JNIEXPORT void JNICALL
Java_com_leaf_osuradio_discord_NativeDiscord_destroy(JNIEnv *, jobject) {
    ++generation;
    status = 0;
    client.reset();
    discordpp::RunCallbacks();
}
