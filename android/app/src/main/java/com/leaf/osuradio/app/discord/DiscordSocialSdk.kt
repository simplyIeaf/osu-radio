package com.leaf.osuradio.discord

import android.app.Activity

object DiscordSocialSdk {
    @Volatile
    var isAvailable = false
        private set

    fun initialize(activity: Activity) {
        isAvailable = runCatching {
            Class.forName("com.discord.socialsdk.DiscordSocialSdkInit")
                .methods
                .first { it.name == "setEngineActivity" && it.parameterTypes.size == 1 }
                .invoke(null, activity)
            System.loadLibrary("osuradiodiscord")
        }.isSuccess
    }
}
