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

package com.music.spotui.desktop.domain.net

import com.music.spotui.desktop.domain.model.ProxyMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI

class DesktopProxyManagerTest {

    @After
    fun tearDown() {
        DesktopProxyManager.systemProxyReader = { null }
        DesktopProxyManager.configure(ProxyMode.SYSTEM, "")
    }

    @Test
    fun parsesWindowsProxyServerFormats() {
        val simple = DesktopProxyManager.parseWindowsProxyServer("127.0.0.1:10809")
        assertEquals(Proxy.Type.HTTP, simple.http?.type)
        assertEquals("127.0.0.1", simple.http?.host)
        assertEquals(10809, simple.http?.port)
        assertEquals(10809, simple.https?.port)

        val multi = DesktopProxyManager.parseWindowsProxyServer(
            "http=127.0.0.1:10809;https=127.0.0.1:10810;socks=127.0.0.1:10808",
            overrideRaw = "localhost;127.*;<local>",
        )
        assertEquals(10809, multi.http?.port)
        assertEquals(10810, multi.https?.port)
        assertEquals(Proxy.Type.SOCKS, multi.socks?.type)
        assertEquals(10808, multi.socks?.port)
        assertEquals(listOf("localhost", "127.*", "<local>"), multi.bypassPatterns)

        val socksOnly = DesktopProxyManager.parseWindowsProxyServer("socks=127.0.0.1:10808")
        assertNull(socksOnly.http)
        assertNull(socksOnly.https)
        assertEquals(Proxy.Type.SOCKS, socksOnly.socks?.type)

        val httpUrl = DesktopProxyManager.parseWindowsProxyServer("http://127.0.0.1:7890")
        assertEquals("http://127.0.0.1:7890", httpUrl.https?.toUrlString())
    }

    @Test
    fun respectsLoopbackAndBypassPatterns() {
        DesktopProxyManager.systemProxyReader = {
            SystemProxySnapshot(
                enabled = true,
                proxyServer = "http=127.0.0.1:10809;https=127.0.0.1:10809",
                proxyOverride = "192.168.*;<local>;*.internal.lan",
            )
        }
        DesktopProxyManager.configure(ProxyMode.SYSTEM, "")

        val proxied = DesktopProxyManager.proxySelector.select(URI("https://music.youtube.com/youtubei/v1/player"))
        assertEquals(1, proxied.size)
        assertEquals(Proxy.Type.HTTP, proxied[0].type())
        assertEquals(10809, (proxied[0].address() as InetSocketAddress).port)

        assertEquals(listOf(Proxy.NO_PROXY), DesktopProxyManager.proxySelector.select(URI("http://127.0.0.1:8080/cb")))
        assertEquals(listOf(Proxy.NO_PROXY), DesktopProxyManager.proxySelector.select(URI("http://localhost:3000/")))
        assertEquals(listOf(Proxy.NO_PROXY), DesktopProxyManager.proxySelector.select(URI("http://192.168.1.5/test")))
        assertEquals(listOf(Proxy.NO_PROXY), DesktopProxyManager.proxySelector.select(URI("http://intranet/api")))
        assertEquals(listOf(Proxy.NO_PROXY), DesktopProxyManager.proxySelector.select(URI("https://box.internal.lan/")))
    }

    @Test
    fun modesAndFfmpegEnvironmentPropagationWork() {
        DesktopProxyManager.systemProxyReader = {
            SystemProxySnapshot(enabled = true, proxyServer = "127.0.0.1:10809")
        }

        // SYSTEM mode
        DesktopProxyManager.configure(ProxyMode.SYSTEM, "")
        assertEquals("http://127.0.0.1:10809", DesktopProxyManager.resolveFfmpegHttpProxy("https://rr1.googlevideo.com/videoplayback"))
        assertNull(DesktopProxyManager.resolveFfmpegHttpProxy("http://127.0.0.1:9000/local.mp3"))

        val sysPb = ProcessBuilder("ffmpeg")
        DesktopProxyManager.applyToProcessBuilder(sysPb, "https://rr1.googlevideo.com/videoplayback")
        assertEquals("http://127.0.0.1:10809", sysPb.environment()["https_proxy"])
        assertEquals("http://127.0.0.1:10809", sysPb.environment()["HTTP_PROXY"])

        // MANUAL HTTP mode overrides system proxy
        DesktopProxyManager.configure(ProxyMode.MANUAL, "http://127.0.0.1:7890")
        assertEquals("http://127.0.0.1:7890", DesktopProxyManager.resolveFfmpegHttpProxy("https://rr1.googlevideo.com/videoplayback"))
        assertNotNull(DesktopProxyManager.describeActiveStatus().takeIf { it.contains("7890") })

        // MANUAL SOCKS mode proxies JVM but not FFmpeg HTTP env
        DesktopProxyManager.configure(ProxyMode.MANUAL, "socks5://127.0.0.1:10808")
        val socksSelected = DesktopProxyManager.proxySelector.select(URI("https://music.youtube.com/"))
        assertEquals(Proxy.Type.SOCKS, socksSelected[0].type())
        assertNull(DesktopProxyManager.resolveFfmpegHttpProxy("https://rr1.googlevideo.com/videoplayback"))

        // DIRECT mode strips inherited proxy vars
        DesktopProxyManager.configure(ProxyMode.DIRECT, "")
        val directPb = ProcessBuilder("ffmpeg")
        directPb.environment()["http_proxy"] = "http://stale:8080"
        directPb.environment()["HTTPS_PROXY"] = "http://stale:8080"
        DesktopProxyManager.applyToProcessBuilder(directPb, "https://rr1.googlevideo.com/videoplayback")
        assertTrue(directPb.environment()["http_proxy"] == null)
        assertTrue(directPb.environment()["HTTPS_PROXY"] == null)
        assertEquals(listOf(Proxy.NO_PROXY), DesktopProxyManager.proxySelector.select(URI("https://music.youtube.com/")))
    }
}
