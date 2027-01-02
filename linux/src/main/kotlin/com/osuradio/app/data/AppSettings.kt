package com.osuradio.app.data

enum class AppTheme { PINK }

enum class AnimationStyle { SLIDE, FADE, SCALE, NONE }

enum class AudioTransition { NONE, FADE_IN_OUT, CROSSFADE, SWOOSH }

enum class RepeatMode { NONE, ONE, ALL }

enum class AppFont(val label: String, val regular: String, val bold: String?) {
    DEFAULT       ("Default",       "",                    null),
    LATO          ("Lato",          "lato-regular.ttf",          "lato-bold.ttf"),
    POPPINS       ("Poppins",       "poppins-regular.ttf",       "poppins-bold.ttf"),
    ANTON         ("Anton",         "anton-regular.ttf",         null),
    ARVO          ("Arvo",          "arvo-regular.ttf",          "arvo-bold.ttf"),
    BANGERS       ("Bangers",       "bangers-regular.ttf",       null),
    PLAY          ("Play",          "play-regular.ttf",          "play-bold.ttf"),
    HIND          ("Hind",          "hind-regular.ttf",          "hind-bold.ttf"),
    PACIFICO      ("Pacifico",      "pacifico-regular.ttf",      null),
    AMARANTE      ("Amarante",      "amarante-regular.ttf",      null),
    ABEL          ("Abel",          "abel-regular.ttf",          null),
    ACME          ("Acme",          "acme-regular.ttf",          null),
    ALLERTA       ("Allerta",       "allerta-regular.ttf",       null),
    SARPANCH      ("Sarpanch",      "sarpanch-regular.ttf",      "sarpanch-bold.ttf"),
    LOBSTER       ("Lobster",       "lobster-regular.ttf",       null),
    RIGHTEOUS     ("Righteous",     "righteous-regular.ttf",     null),
    COURGETTE     ("Courgette",     "courgette-regular.ttf",     null),
    PHILOSOPHER   ("Philosopher",   "philosopher-regular.ttf",   "philosopher-bold.ttf"),
    MARCELLUS     ("Marcellus",     "marcellus-regular.ttf",     null),
    CREEPSTER     ("Creepster",     "creepster-regular.ttf",     null),
    AUDIOWIDE     ("Audiowide",     "audiowide-regular.ttf",     null),
    BUNGEE        ("Bungee",        "bungee-regular.ttf",        null),
    GUDEA         ("Gudea",         "gudea-regular.ttf",         "gudea-bold.ttf"),
    YANTRA_NAV    ("Yantramanav",   "yantramanav-regular.ttf",   "yantramanav-bold.ttf"),
    VOLKHOV       ("Volkhov",       "volkhov-regular.ttf",       "volkhov-bold.ttf"),
    RIBEYE        ("Ribeye",        "ribeye-regular.ttf",        null)
}

enum class AppFontSize(val label: String, val scale: Float) {
    SMALL    ("Small",        0.85f),
    DEFAULT  ("Default",      1f),
    LARGE    ("Large",        1.15f),
    XLARGE   ("Extra Large",  1.3f)
}

enum class EqPreset(val label: String, val bandLevels: List<Int>) {
    FLAT         ("Flat",          listOf(    0,    0,    0,    0,    0)),
    BASS_BOOST   ("Bass Boost",    listOf(  800,  400,    0,    0,    0)),
    TREBLE_BOOST ("Treble Boost",  listOf(    0,    0,    0,  400,  800)),
    VOCAL        ("Vocal",         listOf( -300,    0,  500,  400, -100)),
    ELECTRONIC   ("Electronic",    listOf(  400,  300,    0,  300,  400)),
    ROCK         ("Rock",          listOf(  600,  300, -100,  400,  600)),
}

data class EqualizerSettings(
    val enabled: Boolean = false,
    val preset: EqPreset = EqPreset.FLAT,
    val bandLevels: List<Int> = listOf(0, 0, 0, 0, 0)
)

data class ThemeColors(
    val primary: Long? = null,
    val onPrimary: Long? = null,
    val secondary: Long? = null,
    val onSecondary: Long? = null,
    val tertiary: Long? = null,
    val background: Long? = null,
    val onBackground: Long? = null,
    val surface: Long? = null,
    val onSurface: Long? = null,
    val surfaceVariant: Long? = null,
    val onSurfaceVariant: Long? = null
)

data class AppSettings(
    val theme: AppTheme = AppTheme.PINK,
    val themeColors: ThemeColors = ThemeColors(),
    val animationStyle: AnimationStyle = AnimationStyle.SLIDE,
    val audioTransition: AudioTransition = AudioTransition.FADE_IN_OUT,
    val shuffle: Boolean = false,
    val repeat: RepeatMode = RepeatMode.NONE,
    val volume: Float = 1.0f,
    val autoCheckUpdates: Boolean = true,
    val lastDismissedVersion: String = "",
    val syncWithOsuDroid: Boolean = false,
    val equalizerSettings: EqualizerSettings = EqualizerSettings(),
    val loudnessNormalization: Boolean = false,
    val loudnessGainDb: Int = 3,
    val audioOutputDevice: String = "",
    val audioCompatibility: Boolean = false,
    val showAsRaster: Boolean = false,
    val lastTab: Int = 0,
    val uiScale: Float = 1f,
    val appFont: AppFont = AppFont.DEFAULT,
    val fontSize: AppFontSize = AppFontSize.DEFAULT,
    val discordRichPresence: Boolean = false
)
