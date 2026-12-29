package com.osuradio.app.utils

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.osuradio.app.data.AnimationStyle
import com.osuradio.app.data.AppFont
import com.osuradio.app.data.AppFontSize
import com.osuradio.app.data.AppSettings
import com.osuradio.app.data.AppTheme
import com.osuradio.app.data.AudioTransition
import com.osuradio.app.data.EqPreset
import com.osuradio.app.data.EqualizerSettings
import com.osuradio.app.data.Playlist
import com.osuradio.app.data.RepeatMode
import com.osuradio.app.data.ThemeColors
import java.util.UUID

internal object ConfigRepair {

    fun repair(root: JsonObject): ConfigManager.Config =
        ConfigManager.Config(
            settings = settings(root.child("settings")),
            playlists = playlists(root.get("playlists"))
        )

    private fun settings(s: JsonObject): AppSettings {
        val d = AppSettings()
        return AppSettings(
            theme = s.enum<AppTheme>("theme", d.theme),
            themeColors = themeColors(s.child("themeColors")),
            animationStyle = s.enum<AnimationStyle>("animationStyle", d.animationStyle),
            audioTransition = s.enum<AudioTransition>("audioTransition", d.audioTransition),
            shuffle = s.bool("shuffle", d.shuffle),
            repeat = s.enum<RepeatMode>("repeat", d.repeat),
            volume = s.float("volume", d.volume, 0f, 1f),
            autoCheckUpdates = s.bool("autoCheckUpdates", d.autoCheckUpdates),
            lastDismissedVersion = s.string("lastDismissedVersion", d.lastDismissedVersion),
            syncWithOsuDroid = s.bool("syncWithOsuDroid", d.syncWithOsuDroid),
            equalizerSettings = equalizer(s.child("equalizerSettings")),
            loudnessNormalization = s.bool("loudnessNormalization", d.loudnessNormalization),
            loudnessGainDb = s.int("loudnessGainDb", d.loudnessGainDb, 0..10),
            audioOutputDevice = s.string("audioOutputDevice", d.audioOutputDevice),
            audioCompatibility = s.bool("audioCompatibility", d.audioCompatibility),
            lastTab = s.int("lastTab", d.lastTab, 0..3),
            showAsRaster = s.bool("showAsRaster", d.showAsRaster),
            uiScale = s.float("uiScale", d.uiScale, 0.8f, 1.6f),
            appFont = s.enum<AppFont>("appFont", d.appFont),
            fontSize = s.enum<AppFontSize>("fontSize", d.fontSize),
            discordRichPresence = s.bool("discordRichPresence", d.discordRichPresence)
        )
    }

    private fun themeColors(c: JsonObject) = ThemeColors(
        primary = c.long("primary"),
        onPrimary = c.long("onPrimary"),
        secondary = c.long("secondary"),
        onSecondary = c.long("onSecondary"),
        tertiary = c.long("tertiary"),
        background = c.long("background"),
        onBackground = c.long("onBackground"),
        surface = c.long("surface"),
        onSurface = c.long("onSurface"),
        surfaceVariant = c.long("surfaceVariant"),
        onSurfaceVariant = c.long("onSurfaceVariant")
    )

    private fun equalizer(e: JsonObject): EqualizerSettings {
        val preset = e.enum<EqPreset>("preset", EqPreset.FLAT)
        val levels = e.get("bandLevels")
            ?.takeIf { it.isJsonArray }
            ?.asJsonArray
            ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isNumber }?.asInt?.coerceIn(-1500, 1500) }
            ?.takeIf { it.size == preset.bandLevels.size }
        return EqualizerSettings(
            enabled = e.bool("enabled", false),
            preset = preset,
            bandLevels = levels ?: preset.bandLevels
        )
    }

    private fun playlists(element: JsonElement?): MutableList<Playlist> {
        val list = mutableListOf<Playlist>()
        if (element == null || !element.isJsonArray) return list
        element.asJsonArray.forEach { entry ->
            if (!entry.isJsonObject) return@forEach
            val o = entry.asJsonObject
            val name = o.string("name", "")
            if (name.isEmpty()) return@forEach
            val songIds = o.get("songIds")
                ?.takeIf { it.isJsonArray }
                ?.asJsonArray
                ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.asString }
                .orEmpty()
            val id = o.string("id", "").ifEmpty { UUID.randomUUID().toString() }
            list.add(Playlist(id = id, name = name, songIds = songIds))
        }
        return list
    }

    private fun JsonObject.child(key: String): JsonObject =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()

    private fun JsonObject.primitive(key: String): JsonPrimitive? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive

    private fun JsonObject.bool(key: String, default: Boolean): Boolean =
        primitive(key)?.takeIf { it.isBoolean }?.asBoolean ?: default

    private fun JsonObject.string(key: String, default: String): String =
        primitive(key)?.takeIf { it.isString }?.asString ?: default

    private fun JsonObject.number(key: String): JsonPrimitive? =
        primitive(key)?.takeIf { it.isNumber }

    private fun JsonObject.float(key: String, default: Float, min: Float, max: Float): Float =
        number(key)?.asFloat?.takeIf { it.isFinite() }?.coerceIn(min, max) ?: default

    private fun JsonObject.int(key: String, default: Int, range: IntRange): Int =
        number(key)?.asDouble?.toInt()?.coerceIn(range.first, range.last) ?: default

    private fun JsonObject.long(key: String): Long? =
        number(key)?.let { runCatching { it.asBigDecimal.longValueExact() }.getOrNull() }

    private inline fun <reified T : Enum<T>> JsonObject.enum(key: String, default: T): T {
        val name = string(key, "")
        return enumValues<T>().firstOrNull { it.name == name } ?: default
    }
}
