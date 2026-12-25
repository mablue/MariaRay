import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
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
val appVersion = "$verMajor.$verMinor.$buildNum"

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":shared"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
}

compose.desktop {
    application {
        mainClass = "com.mariaray.desktop.MainKt"

        nativeDistributions {
            targetFormats(
                TargetFormat.Msi,
                TargetFormat.Exe,
                TargetFormat.Deb,
                TargetFormat.Dmg
            )
            packageName = "MariaRay"
            packageVersion = appVersion
            description = "MariaRay Multi-Core Censorship Bypass, Proxy Discovery & Serverless Nostr Mesh"
            vendor = "MariaRay"
            includeAllModules = true

            val resDir = project.layout.projectDirectory.dir("resources")
            appResourcesRootDir.set(resDir)

            windows {
                menuGroup = "MariaRay"
                upgradeUuid = "8B27E9B4-8A41-4A10-9F53-3288C6D1A2B4"
                perUserInstall = true
                shortcut = true
                val winIcon = project.file("icons/icon.ico")
                if (winIcon.exists()) iconFile.set(winIcon)
            }
            linux {
                packageName = "mariaray"
                debMaintainer = "mariaray@users.noreply.github.com"
                menuGroup = "Network"
                appCategory = "Network"
                val linuxIcon = project.file("icons/icon.png")
                if (linuxIcon.exists()) iconFile.set(linuxIcon)
            }
            macOS {
                bundleID = "com.mariaray.desktop"
                appCategory = "public.app-category.utilities"
                val macIcon = project.file("icons/icon.icns")
                if (macIcon.exists()) iconFile.set(macIcon)
            }
        }
    }
}
