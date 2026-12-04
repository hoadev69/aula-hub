package com.aula.hub.bridge

import org.junit.Assert.assertTrue
import org.junit.Test

class WebHidPolyfillTest {

    @Test
    fun `polyfill exposes required WebHID APIs`() {
        val script = WebHidPolyfill.buildDocumentStartScript()
        listOf(
            "navigator.hid",
            "getDevices",
            "requestDevice",
            "open",
            "close",
            "sendReport",
            "sendFeatureReport",
            "receiveFeatureReport",
            "inputreport",
            "connect",
            "disconnect"
        ).forEach { token ->
            assertTrue("Missing WebHID token: $token", script.contains(token))
        }
    }
}
