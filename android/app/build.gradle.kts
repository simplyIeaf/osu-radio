val versions: Map<String, String> = buildMap {
    var section = ""
    rootProject.file("../version.toml").forEachLine { raw ->
        val line = raw.substringBefore('#').trim()
        if (line.startsWith("[")) {
            section = line.removeSurrounding("[", "]")
        } else if ('=' in line) {
            put("$section.${line.substringBefore('=').trim()}", line.substringAfter('=').trim().removeSurrounding("\""))
        }
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val discordSdk = file("libs/discord_partner_sdk.aar")

android {
    namespace = "com.leaf.osuradio"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.leaf.osuradio"
        minSdk = 26
        targetSdk = 35
        versionCode = versions.getValue("android.version_code").toInt()
        versionName = versions.getValue("android.version")

        buildConfigField("String", "APP_VERSION", "\"${versions.getValue("android.version")}\"")
        buildConfigField("String", "DISCORD_APP_ID", "\"${versions.getValue("discord.app_id")}\"")

        externalNativeBuild {
            cmake {
                arguments += "-DANDROID_STL=c++_shared"
                if (discordSdk.exists()) arguments += "-DDISCORD_SDK=ON"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    signingConfigs {
        getByName("debug") {
            storeFile = file("../keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("release") {
            storeFile = System.getenv("KEYSTORE_FILE")?.let { rootProject.file(it) }
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = System.getenv("KEY_ALIAS")
            keyPassword = System.getenv("KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
        }
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        compose = true
        buildConfig = true
        prefab = discordSdk.exists()
    }

    packaging {
        jniLibs {
            pickFirsts += "**/libc++_shared.so"
        }
    }
}

dependencies {
    if (discordSdk.exists()) {
        implementation(files(discordSdk))
        implementation(libs.androidx.browser)
    }
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.media3.ui)
    implementation(libs.coil.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.gson)
    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    debugImplementation(libs.androidx.ui.tooling)
    debugImplementation(libs.androidx.ui.test.manifest)
}
