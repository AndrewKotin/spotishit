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

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://maven.pkg.jetbrains.space/public/p/compose/dev")
        maven("https://jitpack.io")
    }
}

rootProject.name = "spotishit-desktop"

// Reuse Spotishit's pure-JVM HTTP and Spotify catalog modules directly from android/
include(":http")
project(":http").projectDir = file("../android/http")
include(":spotify")
project(":spotify").projectDir = file("../android/spotify")

include(":core-domain")
include(":core-audio")
include(":core-data")
include(":core-lyrics")
include(":core-extensions")
include(":core-streaming")
include(":platform-api")
include(":platform-windows")
include(":app-desktop")
