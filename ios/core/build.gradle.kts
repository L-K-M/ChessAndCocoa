// SPDX-License-Identifier: GPL-3.0-or-later
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// Keep the Android and host builds independent of Xcode and Kotlin/Native.
layout.buildDirectory.set(file(providers.gradleProperty("output").getOrElse("build")))

kotlin {
    listOf(iosArm64(), iosSimulatorArm64(), macosArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "CocoaCore"
            isStatic = true
        }
    }
    sourceSets {
        appleMain {
            kotlin.srcDirs(
                "../../chess/src/main/kotlin",
                "../../engine/src/main/kotlin",
                "../../coach/src/main/kotlin",
                "../../app/src/main/kotlin/ch/lkmc/chessandcocoa/session",
            )
            kotlin.exclude("**/Jvm*.kt", "**/UciTransport.kt")
            dependencies {
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.coroutines.core)
            }
        }
    }
}
