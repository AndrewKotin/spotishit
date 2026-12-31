/*
 * Spotishit - an open music player framework.
 * Copyright (C) 2026 Spotishit contributors. Portions are derived from the
 * upstream projects listed in NOTICE.md, whose authors retain their copyright.
 *
 * This file is part of Spotishit and is distributed under the terms of the
 * GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
 * the project root. Spotishit is not affiliated with, endorsed by, or
 * sponsored by any music streaming service.
 */

import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

dependencies {
    implementation(project(":core-domain"))
    implementation(project(":core-audio"))
    implementation(project(":core-data"))
    implementation(project(":core-lyrics"))
    implementation(project(":core-extensions"))
    implementation(project(":core-streaming"))
    implementation(project(":platform-api"))
    implementation(project(":platform-windows"))

    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

compose.desktop {
    application {
        mainClass = "com.music.spotui.desktop.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Dmg)
            packageName = "Spotishit"
            packageVersion = "1.2.0"
            description = "Spotishit Desktop - Open Music Player Framework"
            vendor = "Spotishit Contributors"
            licenseFile.set(project.file("../../LICENSE"))

            modules(
                "java.desktop",
                "java.logging",
                "java.sql",
                "java.naming",
                "java.management",
                "java.instrument",
                "java.scripting",
                "java.net.http",
                "java.xml",
                "jdk.httpserver",
                "jdk.unsupported",
                "jdk.crypto.ec",
            )

            windows {
                menuGroup = "Spotishit"
                upgradeUuid = "8d6b2d47-5e1c-4a0d-b7c1-903a4b5d12a7"
                iconFile.set(project.file("src/main/resources/spotishit.ico"))
                shortcut = true
                perUserInstall = true
            }
        }
    }
}
