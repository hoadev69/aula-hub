package com.aula.hub.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewDesktopConfigTest {

    @Test
    fun `effectiveUserAgent selects desktop or default Android UA`() {
        val androidUa = "Mozilla/5.0 (Linux; Android 15; SM-F936B; wv) AppleWebKit/537.36"
        val desktop = WebViewDesktopConfig.effectiveUserAgent(true, androidUa)
        assertTrue(desktop.contains("X11; Linux x86_64"))
        assertFalse(desktop.contains("; wv"))
        assertFalse(desktop.contains("Mobile"))

        assertEquals(androidUa, WebViewDesktopConfig.effectiveUserAgent(false, androidUa))
    }

    @Test
    fun `desktop viewport script adjusts width without spoofing screen or hiding DOM`() {
        val script = WebViewDesktopConfig.buildDesktopViewportScript(1280)
        assertTrue(script.contains("window.innerWidth >= 1280"))
        assertTrue(script.contains("width=1280, initial-scale=1.0"))
        assertTrue(script.contains("new Event('resize')"))
        assertFalse(script.contains("screen.width ="))
        assertFalse(script.contains("screen.height ="))
        assertFalse(script.contains("style.display = 'none'"))
    }

    @Test
    fun `diagnostics script collects all required viewport and screen fields`() {
        val script = WebViewDesktopConfig.buildDiagnosticsScript()
        listOf(
            "innerWidth",
            "innerHeight",
            "outerWidth",
            "outerHeight",
            "screen.width",
            "screen.height",
            "screen.availWidth",
            "screen.availHeight",
            "clientWidth",
            "clientHeight",
            "devicePixelRatio",
            "visualViewport",
            "navigator.userAgent",
            "meta[name=\"viewport\"]",
            "[AULA-DIAG]"
        ).forEach { token ->
            assertTrue("Missing diagnostics field: $token", script.contains(token))
        }
    }

    @Test
    fun `console banner suppresses only ViewTransition noise and preserves other JS errors`() {
        assertTrue(shouldSuppressConsoleErrorBanner("ViewTransition failed: [object DOMException]"))
        assertFalse(shouldSuppressConsoleErrorBanner("TypeError: Cannot read properties of undefined"))
    }
}
