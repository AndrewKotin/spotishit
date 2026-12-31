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
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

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
        jvmArgs(
            "-Djava.net.useSystemProxies=true",
            "-XX:+UseG1GC",
            "-XX:MaxGCPauseMillis=25",
            "-XX:MinHeapFreeRatio=15",
            "-XX:MaxHeapFreeRatio=30",
            "-XX:+UseStringDeduplication",
            "-Xms64m",
            "-Xmx512m",
        )

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb, TargetFormat.Dmg)
            packageName = "Spotishit"
            packageVersion = "1.4.0"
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

// Strip debug symbols (.pdb, 290+ MB) and non-Windows native libs from packaged JARs
// on Windows builds so the portable ZIP and installer shrink by ~90 MB with zero runtime impact.
tasks.matching { it.name == "createDistributable" }.configureEach {
    doLast {
        if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) return@doLast
        val appDir = layout.buildDirectory.dir("compose/binaries/main/app/Spotishit/app").get().asFile
        if (!appDir.isDirectory) return@doLast

        fun stripJar(jar: File, keepPredicate: (String) -> Boolean) {
            val beforeBytes = jar.length()
            val tmp = File(jar.parentFile, "${jar.name}.stripped")
            var removed = 0
            ZipFile(jar).use { zf ->
                ZipOutputStream(tmp.outputStream().buffered()).use { zos ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!keepPredicate(entry.name)) {
                            removed++
                            continue
                        }
                        val outEntry = ZipEntry(entry.name).apply { time = entry.time }
                        zos.putNextEntry(outEntry)
                        if (!entry.isDirectory) {
                            zf.getInputStream(entry).use { it.copyTo(zos) }
                        }
                        zos.closeEntry()
                    }
                }
            }
            if (removed > 0 && tmp.length() < beforeBytes) {
                val afterBytes = tmp.length()
                if (jar.delete() && tmp.renameTo(jar)) {
                    logger.lifecycle(
                        "[optimize] Stripped $removed entries from ${jar.name}: " +
                            "${"%.2f".format(beforeBytes / 1_048_576.0)} MB -> ${"%.2f".format(afterBytes / 1_048_576.0)} MB",
                    )
                } else {
                    tmp.delete()
                }
            } else {
                tmp.delete()
            }
        }

        appDir.listFiles { f -> f.isFile && f.name.startsWith("onnxruntime-") && f.name.endsWith(".jar") }?.forEach { jar ->
            stripJar(jar) { name ->
                when {
                    name.endsWith(".pdb", ignoreCase = true) -> false
                    name.startsWith("ai/onnxruntime/native/") ->
                        name == "ai/onnxruntime/native/" || name.startsWith("ai/onnxruntime/native/win-x64/")
                    else -> true
                }
            }
        }

        appDir.listFiles { f -> f.isFile && f.name.startsWith("sqlite-jdbc-") && f.name.endsWith(".jar") }?.forEach { jar ->
            stripJar(jar) { name ->
                when {
                    name.startsWith("org/sqlite/native/") ->
                        name == "org/sqlite/native/" ||
                            name == "org/sqlite/native/Windows/" ||
                            name.startsWith("org/sqlite/native/Windows/x86_64/")
                    else -> true
                }
            }
        }
    }
}
