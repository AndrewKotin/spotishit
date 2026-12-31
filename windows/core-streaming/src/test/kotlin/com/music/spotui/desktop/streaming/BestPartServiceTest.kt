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

package com.music.spotui.desktop.streaming

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class BestPartServiceTest {

    @Test
    fun `parseHeatmap skips intro and finds true chorus peak`() {
        val raw = """
            {"frameworkUpdates":{"markers":[
              {"heatMarkerRenderer":{"timeRangeStartMillis":0,"markerDurationMillis":10000,"heatMarkerIntensityScoreNormalized":0.95}},
              {"heatMarkerRenderer":{"timeRangeStartMillis":10000,"markerDurationMillis":10000,"heatMarkerIntensityScoreNormalized":0.2}},
              {"heatMarkerRenderer":{"timeRangeStartMillis":20000,"markerDurationMillis":10000,"heatMarkerIntensityScoreNormalized":0.4}},
              {"heatMarkerRenderer":{"timeRangeStartMillis":30000,"markerDurationMillis":10000,"heatMarkerIntensityScoreNormalized":0.88}},
              {"heatMarkerRenderer":{"timeRangeStartMillis":40000,"markerDurationMillis":10000,"heatMarkerIntensityScoreNormalized":0.5}},
              {"heatMarkerRenderer":{"timeRangeStartMillis":50000,"markerDurationMillis":10000,"heatMarkerIntensityScoreNormalized":0.3}}
            ]}}
        """.trimIndent()
        val obj = Json.parseToJsonElement(raw).jsonObject
        val heat = BestPartService.parseHeatmap(obj)
        assertNotNull(heat)
        assertEquals(6, heat!!.intensity.size)
        assertEquals(30_000L, heat.peakStartMs)
    }
}
