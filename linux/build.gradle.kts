import java.net.URI
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

val versions: Map<String, String> = buildMap {
    var section = ""
    file("../version.toml").forEachLine { raw ->
        val line = raw.substringBefore('#').trim()
        if (line.startsWith("[")) {
            section = line.removeSurrounding("[", "]")
        } else if ('=' in line) {
            put("$section.${line.substringBefore('=').trim()}", line.substringAfter('=').trim().removeSurrounding("\""))
        }
    }
}

plugins {
    kotlin("jvm") version "2.3.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21"
    id("org.jetbrains.compose") version "1.11.1"
}

group = "com.osuradio.app"
version = versions.getValue("linux.version")

val generateBuildConfig = tasks.register("generateBuildConfig") {
    val appVersion = versions.getValue("linux.version")
    val discordAppId = versions.getValue("discord.app_id")
    val outputDir = layout.buildDirectory.dir("generated/buildconfig")
    inputs.property("appVersion", appVersion)
    inputs.property("discordAppId", discordAppId)
    outputs.dir(outputDir)
    doLast {
        val target = outputDir.get().file("com/osuradio/app/BuildConfig.kt").asFile
        target.parentFile.mkdirs()
        target.writeText(
            """
            package com.osuradio.app

            object BuildConfig {
                const val APP_VERSION: String = "$appVersion"
                const val VERSION_NAME: String = "$appVersion"
                const val DISCORD_APP_ID: String = "$discordAppId"
            }
            """.trimIndent() + "\n"
        )
    }
}

kotlin {
    jvmToolchain(21)
    sourceSets.main {
        kotlin.srcDir(generateBuildConfig)
    }
}

compose.desktop {
    application {
        mainClass = "com.osuradio.app.MainKt"
        jvmArgs += listOf(
            "-Xms64m",
            "-XX:MaxRAMPercentage=100",
            "-XX:MaxMetaspaceSize=192m",
            "-XX:+UseSerialGC",
            "-XX:MinHeapFreeRatio=10",
            "-XX:MaxHeapFreeRatio=30"
        )

        nativeDistributions {
            targetFormats(TargetFormat.AppImage, TargetFormat.Deb)
            packageName = "osu-radio"
            packageVersion = versions.getValue("linux.version")
            description = "Music player that lets you play osu! beatmap songs"
            vendor = "simplyIeaf"
            licenseFile = rootProject.file("../LICENSE")
            modules("java.desktop", "java.logging", "java.xml", "jdk.unsupported", "jdk.crypto.ec")

            linux {
                iconFile.set(rootProject.file("src/main/resources/ic_app_logo.png"))
                packageName = "osu-radio"
            }
        }

        buildTypes {
            release {
                proguard {
                    isEnabled.set(false)
                }
            }
        }
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    implementation("org.jetbrains.compose.ui:ui-desktop:1.11.1")
    implementation("org.jetbrains.compose.foundation:foundation-desktop:1.11.1")
    implementation("org.jetbrains.compose.animation:animation-desktop:1.11.1")

    // Provides Dispatchers.Main on the Swing EDT (matches coroutines-core pulled by Compose).
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.9.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.code.gson:gson:2.11.0")

    // mp3 + ogg/vorbis decoding through javax.sound.sampled SPI
    implementation("com.googlecode.soundlibs:mp3spi:1.9.5.4")
    implementation("com.googlecode.soundlibs:vorbisspi:1.0.3.3")

    implementation(kotlin("stdlib"))
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
        freeCompilerArgs.add("-Xjdk-release=21")
    }
}

val ffmpegBinary: Provider<RegularFile> = layout.buildDirectory.file("ffmpeg/ffmpeg")

val downloadFfmpeg = tasks.register("downloadFfmpeg") {
    outputs.file(ffmpegBinary)
    doLast {
        val bin = ffmpegBinary.get().asFile
        if (bin.exists()) return@doLast
        bin.parentFile.mkdirs()
        val archive = bin.parentFile.resolve("ffmpeg.tar.xz")
        try {
            val url = URI(
                "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-linux64-gpl.tar.xz"
            ).toURL()
            url.openStream().use { input -> archive.outputStream().use { input.copyTo(it) } }
            check(archive.length() > 0) { "downloaded ffmpeg archive is empty" }
            val exit = ProcessBuilder(
                "tar", "-xJf", archive.absolutePath, "-C", bin.parentFile.absolutePath
            ).start().waitFor()
            check(exit == 0) { "could not extract ffmpeg archive" }
            val extracted = bin.parentFile.listFiles()
                ?.firstOrNull { it.isDirectory && it.name.startsWith("ffmpeg-") }
                ?: error("ffmpeg archive did not contain an ffmpeg directory")
            val ffmpeg = extracted.resolve("bin").resolve("ffmpeg")
            check(ffmpeg.isFile) { "ffmpeg binary not found in archive" }
            ffmpeg.copyTo(bin, overwrite = true)
            bin.setExecutable(true)
            archive.delete()
            extracted.deleteRecursively()
        } catch (e: Exception) {
            logger.warn("Could not bundle a static ffmpeg (${e.message}); the app will fall back to a system ffmpeg")
            bin.delete()
            archive.delete()
        }
    }
}

tasks.named<org.gradle.api.tasks.Copy>("processResources") {
    dependsOn(downloadFfmpeg)
    from(ffmpegBinary) { into("native") }
}
