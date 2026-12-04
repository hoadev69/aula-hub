package com.aula.hub.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WebViewZoomCalculatorTest {

    @Test
    fun `default zoom is 70 percent and reset returns to 70`() {
        assertEquals(70, WebViewZoomCalculator.DEFAULT_ZOOM_PERCENT)
        assertEquals(60, WebViewZoomCalculator.zoomOut(70))
        assertEquals(80, WebViewZoomCalculator.zoomIn(70))
    }

    @Test
    fun `zoomIn and zoomOut step by 10 percent and clamp to 50-200`() {
        assertEquals(110, WebViewZoomCalculator.zoomIn(100))
        assertEquals(200, WebViewZoomCalculator.zoomIn(195))
        assertEquals(200, WebViewZoomCalculator.zoomIn(200))

        assertEquals(90, WebViewZoomCalculator.zoomOut(100))
        assertEquals(50, WebViewZoomCalculator.zoomOut(55))
        assertEquals(50, WebViewZoomCalculator.zoomOut(50))
    }

    @Test
    fun `computeZoomFactor calculates accurate initial, step, and reset multipliers`() {
        // Initial 100% WebView viewport -> 70% default zoom
        assertEquals(0.7f, WebViewZoomCalculator.computeZoomFactor(100, 70), 0.0001f)
        // Reload / recreation restoring 120% from 100% viewport
        assertEquals(1.2f, WebViewZoomCalculator.computeZoomFactor(100, 120), 0.0001f)
        // Reset from 200% -> 70%
        assertEquals(0.35f, WebViewZoomCalculator.computeZoomFactor(200, 70), 0.0001f)
        // Reset from 50% -> 70%
        assertEquals(1.4f, WebViewZoomCalculator.computeZoomFactor(50, 70), 0.0001f)
    }

    @Test
    fun `percentFromScale clamps pinch zoom within 50 to 200 and falls back to 70`() {
        assertEquals(150, WebViewZoomCalculator.percentFromScale(3.0f, 2.0f))
        assertEquals(50, WebViewZoomCalculator.percentFromScale(0.2f, 2.0f))
        assertEquals(200, WebViewZoomCalculator.percentFromScale(6.0f, 2.0f))
        assertEquals(70, WebViewZoomCalculator.percentFromScale(1.0f, 0.0f))
    }

    @Test
    fun `computeScaleZoomFactor resets accurately to 70 after pinch zoom`() {
        // Baseline 2.0f, current 2.74f (137% after pinch), resetting to 70% (target 1.4f) -> 1.4 / 2.74
        val resetFactor = WebViewZoomCalculator.computeScaleZoomFactor(
            currentScale = 2.74f,
            baselineScale = 2.0f,
            currentPercent = 137,
            targetPercent = WebViewZoomCalculator.DEFAULT_ZOOM_PERCENT
        )
        assertEquals(1.4f / 2.74f, resetFactor, 0.0001f)

        // Fallback when scale is null
        val fallbackFactor = WebViewZoomCalculator.computeScaleZoomFactor(
            currentScale = null,
            baselineScale = null,
            currentPercent = 100,
            targetPercent = 70
        )
        assertEquals(0.7f, fallbackFactor, 0.0001f)
    }
}
