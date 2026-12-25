import java.net.HttpURLConnection
import java.net.URI
import java.util.Properties
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

val versionProps = Properties().apply {
    val f = rootProject.file("version.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val verMajor = versionProps.getProperty("major", "2").trim()
val verMinor = versionProps.getProperty("minor", "0").trim()

val buildNum = (System.getenv("VERSION_CODE")?.toIntOrNull()
    ?: System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
    ?: 1)

val splitApks = (providers.gradleProperty("splitApks").orNull
    ?: providers.gradleProperty("enableAbiSplits").orNull)
    ?.toBoolean() ?: false

val targetStore = providers.gradleProperty("targetStore").orNull ?: "all"
val signingProfile = providers.gradleProperty("signingProfile").orNull ?: when (targetStore) {
    "bazaar", "myket" -> "market"
    "play" -> "play"
    else -> "stable"
}

android {
    namespace = "com.mariaray.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mariaray.app"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNum
        versionName = "$verMajor.$verMinor.$buildNum"
        buildConfigField("String", "TARGET_STORE", "\"$targetStore\"")
    }

    fun optionalKeystorePassword(fileName: String): String {
        val f = file("${rootDir}/keystore/$fileName")
        return if (f.exists()) f.readText().trim() else ""
    }

    signingConfigs {
        create("debugConfig") {
            storeFile = file("${rootDir}/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        create("stable") {
            storeFile = file("${rootDir}/keystore/mariaray.jks")
            storePassword = optionalKeystorePassword("mariaray-keystore-password.txt")
            keyAlias = "mariaray"
            keyPassword = optionalKeystorePassword("mariaray-keystore-password.txt")
        }
        create("market") {
            storeFile = file("${rootDir}/keystore/mariaray-market.jks")
            storePassword = optionalKeystorePassword("mariaray-market-password.txt")
            keyAlias = "mariaray_market"
            keyPassword = optionalKeystorePassword("mariaray-market-password.txt")
        }
        create("play") {
            storeFile = file("${rootDir}/keystore/mariaray-play.jks")
            storePassword = optionalKeystorePassword("mariaray-play-password.txt")
            keyAlias = "mariaray_play"
            keyPassword = optionalKeystorePassword("mariaray-play-password.txt")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debugConfig")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName(signingProfile)
        }
    }

    if (splitApks) {
        splits {
            abi {
                isEnable = true
                reset()
                include("armeabi-v7a", "arm64-v8a", "x86_64")
                isUniversalApk = false
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += "META-INF/hevtunnel_release.kotlin_module"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

if (splitApks) {
    val abiCodes = mapOf("armeabi-v7a" to 1, "arm64-v8a" to 2, "x86_64" to 3)
    androidComponents {
        onVariants { variant ->
            variant.outputs.forEach { output ->
                val abi = output.filters.find {
                    it.filterType == com.android.build.api.variant.FilterConfiguration.FilterType.ABI
                }?.identifier
                val baseCode = output.versionCode.orNull ?: buildNum
                output.versionCode.set(baseCode * 10 + (abiCodes[abi] ?: 0))
            }
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Jetpack Compose (Material 3)
    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3:1.3.0")
    implementation("androidx.compose.material:material-icons-extended:1.7.4")
    implementation("androidx.navigation:navigation-compose:2.8.3")

    // Room Persistence (KSP)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // Preferences DataStore
    implementation("androidx.datastore:datastore-preferences:1.1.1")

    // Pure-Kotlin/Java QR code bitmap generation & offline decoding
    implementation("com.google.zxing:core:3.5.3")

    // CameraX 1.3.4 (compileSdk 34 compatible) for live camera QR scanning
    val cameraxVersion = "1.3.4"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")

    // In-process JNI hev-socks5-tunnel bridging VpnService TUN FD to SOCKS5 without CLOEXEC issues
    // runtimeOnly isolates its Kotlin 2.2.0 metadata from Kotlin 2.0.20 compile & AGP Lint analysis
    runtimeOnly("com.zaneschepke:hevtunnel:1.0.1") {
        exclude(group = "androidx.core")
        exclude(group = "org.jetbrains.kotlin")
    }
}

val skipLocalCoreDownload = providers.gradleProperty("skipLocalCoreDownload").orNull?.toBoolean() ?: false

val ensureArm64Cores by tasks.registering {
    group = "build setup"
    description = "Ensures arm64-v8a and x86_64 sing-box and Xray native core binaries are bundled in jniLibs"
    val targetAbis = listOf("arm64-v8a", "x86_64")

    onlyIf {
        !skipLocalCoreDownload && targetAbis.any { abi ->
            val dir = file("src/main/jniLibs/$abi")
            val sb = File(dir, "libsingbox.so")
            val xr = File(dir, "libxray.so")
            !sb.exists() || sb.length() < 1_000_000L || !xr.exists() || xr.length() < 1_000_000L
        }
    }

    doLast {
        fun openFollowingRedirects(urlStr: String, followAll: Boolean = true): HttpURLConnection {
            var current = urlStr
            repeat(6) {
                val conn = (URI.create(current).toURL().openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "MariaRay-Gradle-CoreSync/2.2")
                }
                val code = conn.responseCode
                if (!followAll && code in 300..399) return conn
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location") ?: return conn
                    conn.disconnect()
                    current = URI.create(current).resolve(loc).toString()
                } else {
                    return conn
                }
            }
            error("Too many redirects for $urlStr")
        }

        fun resolveLatestTag(repo: String, fallback: String): String {
            return try {
                val conn = openFollowingRedirects("https://github.com/$repo/releases/latest", followAll = false)
                val loc = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                val tag = loc.substringAfterLast("/tag/", "").trim()
                tag.ifBlank { fallback }
            } catch (_: Exception) {
                fallback
            }
        }

        val xrayTag by lazy { resolveLatestTag("XTLS/Xray-core", "v25.3.6") }
        val sbTag by lazy { resolveLatestTag("SagerNet/sing-box", "v1.11.4") }

        for (abi in targetAbis) {
            val jniDir = file("src/main/jniLibs/$abi")
            jniDir.mkdirs()
            val singBoxOut = File(jniDir, "libsingbox.so")
            val xrayOut = File(jniDir, "libxray.so")

            if (!xrayOut.exists() || xrayOut.length() < 1_000_000L) {
                val xrayAssetNames = if (abi == "arm64-v8a") {
                    listOf("Xray-android-arm64-v8a.zip", "Xray-linux-arm64-v8a.zip")
                } else {
                    listOf("Xray-android-amd64.zip", "Xray-linux-64.zip")
                }
                var extracted = false
                for (asset in xrayAssetNames) {
                    val xrayUrl = "https://github.com/XTLS/Xray-core/releases/download/$xrayTag/$asset"
                    val conn = openFollowingRedirects(xrayUrl)
                    if (conn.responseCode !in 200..299) {
                        conn.disconnect()
                        continue
                    }
                    logger.lifecycle("MariaRay: Downloading Xray-core ($xrayTag) $abi from $asset...")
                    ZipInputStream(conn.inputStream.buffered()).use { zis ->
                        while (true) {
                            val entry = zis.nextEntry ?: break
                            if (!entry.isDirectory && entry.name.substringAfterLast('/') == "xray") {
                                val tmp = File(jniDir, "libxray.so.tmp")
                                tmp.outputStream().buffered().use { out -> zis.copyTo(out) }
                                if (!tmp.renameTo(xrayOut)) {
                                    tmp.copyTo(xrayOut, overwrite = true)
                                    tmp.delete()
                                }
                                xrayOut.setExecutable(true, false)
                                extracted = true
                                break
                            }
                        }
                    }
                    conn.disconnect()
                    if (extracted) break
                }
                require(extracted) { "xray binary not found for $abi ($xrayTag)" }
            }

            if (!singBoxOut.exists() || singBoxOut.length() < 1_000_000L) {
                val sbVer = sbTag.removePrefix("v")
                val candidates = if (abi == "arm64-v8a") {
                    listOf(
                        "https://github.com/SagerNet/sing-box/releases/download/$sbTag/sing-box-$sbVer-android-arm64.tar.gz",
                        "https://github.com/SagerNet/sing-box/releases/download/$sbTag/sing-box-$sbVer-linux-arm64.tar.gz"
                    )
                } else {
                    listOf(
                        "https://github.com/SagerNet/sing-box/releases/download/$sbTag/sing-box-$sbVer-android-amd64.tar.gz",
                        "https://github.com/SagerNet/sing-box/releases/download/$sbTag/sing-box-$sbVer-linux-amd64.tar.gz"
                    )
                }
                var extracted = false
                for (sbUrl in candidates) {
                    val conn = openFollowingRedirects(sbUrl)
                    if (conn.responseCode !in 200..299) {
                        conn.disconnect()
                        continue
                    }
                    logger.lifecycle("MariaRay: Downloading sing-box ($sbTag) $abi from $sbUrl...")
                    GZIPInputStream(conn.inputStream.buffered()).use { gzis ->
                        val header = ByteArray(512)
                        while (true) {
                            var readTotal = 0
                            while (readTotal < 512) {
                                val r = gzis.read(header, readTotal, 512 - readTotal)
                                if (r <= 0) break
                                readTotal += r
                            }
                            if (readTotal < 512 || header.all { it == 0.toByte() }) break
                            val name = String(header, 0, 100, Charsets.US_ASCII).trim('\u0000', ' ')
                            val sizeStr = String(header, 124, 12, Charsets.US_ASCII).trim('\u0000', ' ')
                            val size = sizeStr.toLongOrNull(8) ?: 0L
                            val typeFlag = header[156].toInt().toChar()
                            val isTarget = (typeFlag == '0' || typeFlag == '\u0000') &&
                                name.substringAfterLast('/') == "sing-box" && size > 1_000_000L

                            if (isTarget) {
                                val tmp = File(jniDir, "libsingbox.so.tmp")
                                tmp.outputStream().buffered().use { out ->
                                    val buf = ByteArray(16 * 1024)
                                    var rem = size
                                    while (rem > 0) {
                                        val r = gzis.read(buf, 0, minOf(buf.size.toLong(), rem).toInt())
                                        if (r <= 0) break
                                        out.write(buf, 0, r)
                                        rem -= r
                                    }
                                }
                                if (!tmp.renameTo(singBoxOut)) {
                                    tmp.copyTo(singBoxOut, overwrite = true)
                                    tmp.delete()
                                }
                                singBoxOut.setExecutable(true, false)
                                extracted = true
                                break
                            } else if (size > 0) {
                                val padded = ((size + 511) / 512) * 512
                                var rem = padded
                                val skipBuf = ByteArray(8192)
                                while (rem > 0) {
                                    val r = gzis.read(skipBuf, 0, minOf(skipBuf.size.toLong(), rem).toInt())
                                    if (r <= 0) break
                                    rem -= r
                                }
                            }
                        }
                    }
                    conn.disconnect()
                    if (extracted) break
                }
                require(extracted) { "sing-box binary could not be extracted for $abi ($sbTag)" }
            }
            logger.lifecycle("MariaRay cores ready ($abi): libsingbox.so=${singBoxOut.length()}B, libxray.so=${xrayOut.length()}B")
        }
    }
}

tasks.named("preBuild") {
    dependsOn(ensureArm64Cores)
}

