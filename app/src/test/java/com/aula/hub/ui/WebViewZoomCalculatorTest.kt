package com.aula.hub.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WebViewZoomCalculatorTest {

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
    fun `computeZoomFactor calculates accurate WebView zoomBy multiplier`() {
        assertEquals(1.1f, WebViewZoomCalculator.computeZoomFactor(100, 110), 0.0001f)
        assertEquals(0.5f, WebViewZoomCalculator.computeZoomFactor(200, 100), 0.0001f)
        assertEquals(2.0f, WebViewZoomCalculator.computeZoomFactor(50, 100), 0.0001f)
    }

    @Test
    fun `percentFromScale clamps pinch zoom within 50 to 200`() {
        assertEquals(150, WebViewZoomCalculator.percentFromScale(3.0f, 2.0f))
        assertEquals(50, WebViewZoomCalculator.percentFromScale(0.2f, 2.0f))
        assertEquals(200, WebViewZoomCalculator.percentFromScale(6.0f, 2.0f))
        assertEquals(100, WebViewZoomCalculator.percentFromScale(1.0f, 0.0f))
    }

    @Test
    fun `computeScaleZoomFactor uses actual scale to avoid cumulative rounding drift`() {
        // Baseline 2.0f, current 2.74f (137% after pinch), resetting to 100% (target 2.0f) -> 2.0 / 2.74
        val resetFactor = WebViewZoomCalculator.computeScaleZoomFactor(
            currentScale = 2.74f,
            baselineScale = 2.0f,
            currentPercent = 137,
            targetPercent = 100
        )
        assertEquals(2.0f / 2.74f, resetFactor, 0.0001f)

        // Fallback when scale is null
        val fallbackFactor = WebViewZoomCalculator.computeScaleZoomFactor(
            currentScale = null,
            baselineScale = null,
            currentPercent = 100,
            targetPercent = 120
        )
        assertEquals(1.2f, fallbackFactor, 0.0001f)
    }
}
