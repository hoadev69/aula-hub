package com.aula.hub.ui

data class WebViewDiagnosticsInfo(
    val innerWidth: Int = 0,
    val innerHeight: Int = 0,
    val outerWidth: Int = 0,
    val outerHeight: Int = 0,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val availWidth: Int = 0,
    val availHeight: Int = 0,
    val clientWidth: Int = 0,
    val clientHeight: Int = 0,
    val devicePixelRatio: Double = 0.0,
    val visualViewportWidth: Double = 0.0,
    val visualViewportHeight: Double = 0.0,
    val userAgent: String = "",
    val metaViewport: String = "",
    val detectedWarningInfo: String? = null,
    val useWideViewPort: Boolean = true,
    val loadWithOverviewMode: Boolean = true,
    val textZoom: Int = 100,
    val desktopModeEnabled: Boolean = true
)

object WebViewDesktopConfig {

    const val DESKTOP_USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    const val MIN_DESKTOP_VIEWPORT_WIDTH = 1280

    fun effectiveUserAgent(desktopMode: Boolean, defaultUserAgent: String): String =
        if (desktopMode) DESKTOP_USER_AGENT else defaultUserAgent

    /**
     * Adjusts only the viewport meta tag when desktopMode is active and the current
     * CSS layout viewport is narrower than MIN_DESKTOP_VIEWPORT_WIDTH, then triggers
     * a standard window resize event. Does not spoof screen.width/height or hide DOM elements.
     */
    fun buildDesktopViewportScript(minWidth: Int = MIN_DESKTOP_VIEWPORT_WIDTH): String = """
        (function() {
          try {
            if (window.innerWidth >= $minWidth) return;
            var meta = document.querySelector('meta[name="viewport"]');
            if (!meta) {
              meta = document.createElement('meta');
              meta.name = 'viewport';
              (document.head || document.documentElement).appendChild(meta);
            }
            var targetContent = 'width=$minWidth, initial-scale=1.0';
            if (meta.getAttribute('content') !== targetContent) {
              meta.setAttribute('content', targetContent);
              window.dispatchEvent(new Event('resize'));
            }
          } catch (e) {}
        })();
    """.trimIndent()

    /**
     * Collects live viewport, screen, DPR, userAgent, meta viewport, and any visible
     * minimum-window warning DOM info (read-only) and logs via console.log.
     */
    fun buildDiagnosticsScript(): String = """
        (function() {
          try {
            var meta = document.querySelector('meta[name="viewport"]');
            var vv = window.visualViewport;
            var warningMatch = null;
            var candidates = document.querySelectorAll('div, section, p, span');
            for (var i = 0; i < candidates.length && i < 500; i++) {
              var el = candidates[i];
              var txt = (el.textContent || '').trim();
              if (txt.length > 10 && txt.length < 260 &&
                  (txt.indexOf('Cửa sổ quá nhỏ') !== -1 || txt.indexOf('窗口太小') !== -1 || txt.indexOf('too small') !== -1)) {
                var st = window.getComputedStyle(el);
                if (st.display !== 'none' && st.visibility !== 'hidden') {
                  warningMatch = el.tagName + (el.className ? '.' + String(el.className).trim().replace(/\s+/g, '.') : '') + ' (' + Math.round(el.getBoundingClientRect().width) + 'x' + Math.round(el.getBoundingClientRect().height) + ')';
                  break;
                }
              }
            }
            var payload = {
              innerWidth: window.innerWidth || 0,
              innerHeight: window.innerHeight || 0,
              outerWidth: window.outerWidth || 0,
              outerHeight: window.outerHeight || 0,
              screenWidth: screen.width || 0,
              screenHeight: screen.height || 0,
              availWidth: screen.availWidth || 0,
              availHeight: screen.availHeight || 0,
              clientWidth: document.documentElement ? document.documentElement.clientWidth : 0,
              clientHeight: document.documentElement ? document.documentElement.clientHeight : 0,
              devicePixelRatio: window.devicePixelRatio || 1,
              visualViewportWidth: vv ? vv.width : 0,
              visualViewportHeight: vv ? vv.height : 0,
              userAgent: navigator.userAgent || '',
              metaViewport: meta ? (meta.getAttribute('content') || '') : '',
              detectedWarningInfo: warningMatch
            };
            console.log('[AULA-DIAG] ' + JSON.stringify(payload));
            return payload;
          } catch (e) {
            return { error: String(e) };
          }
        })();
    """.trimIndent()
}
