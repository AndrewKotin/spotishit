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

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Reuse Spotishit's pure-JVM InnerTube / NewPipe sources directly without duplicating them.
sourceSets {
    main {
        kotlin.srcDir("../../android/innertube/src/main/kotlin")
    }
}

dependencies {
    api(project(":core-domain"))
    api(project(":http"))
    api(project(":spotify"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    api(libs.okhttp)
    implementation(libs.newpipeextractor)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
