package ru.zhorik.app.search

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TavilyRequestContractTest {
    @Test
    fun usesBearerAuthenticationHeader() {
        val request = buildTavilySearchRequest("tvly-test-secret", "test query")
        assertEquals("Bearer tvly-test-secret", request.authorization)
    }

    @Test
    fun sendsOnlySearchParametersInJsonBody() {
        val request = buildTavilySearchRequest("tvly-test-secret", "test query")
        val body = JSONObject(request.body)
        assertEquals("test query", body.getString("query"))
        assertEquals("basic", body.getString("search_depth"))
        assertEquals(4, body.getInt("max_results"))
        assertFalse(body.has("api_key"))
        assertFalse(request.body.contains("tvly-test-secret"))
    }

    @Test
    fun keepsBearerHeaderSeparateFromBody() {
        val request = buildTavilySearchRequest("tvly-test-secret", "test query")
        assertTrue(request.authorization?.startsWith("Bearer ") == true)
        assertFalse(request.body.contains("Authorization"))
    }
    @Test
    fun jsonEscapesQueryWithoutLeakingCredentials() {
        val request = buildTavilySearchRequest("tvly-private", "quotes: \"hello\" and path \\ test")
        val body = JSONObject(request.body)
        assertEquals("quotes: \"hello\" and path \\ test", body.getString("query"))
        assertFalse(request.body.contains("tvly-private"))
    }

    @Test
    fun keylessModeOmitsBearerAndUsesExplicitModeFlag() {
        val request = buildTavilySearchRequest(null, "test query")
        assertEquals(null, request.authorization)
        assertTrue(request.keyless)
        assertFalse(request.body.contains("api_key"))
    }

    @Test
    fun authenticatedModeDoesNotEnableKeylessFlag() {
        val request = buildTavilySearchRequest("tvly-test-secret", "test query")
        assertFalse(request.keyless)
    }

    @Test
    fun legacyDevKeyFallbackMovesKeyIntoBodyOnlyWhenRequested() {
        val request = buildTavilySearchRequest(
            "tvly-dev-test-secret",
            "test query",
            legacyBodyAuth = true,
        )
        val body = JSONObject(request.body)
        assertEquals(null, request.authorization)
        assertFalse(request.keyless)
        assertTrue(request.legacyBodyAuth)
        assertEquals("tvly-dev-test-secret", body.getString("api_key"))
    }

    @Test
    fun normalAuthenticatedRequestNeverPutsKeyInBody() {
        val request = buildTavilySearchRequest("tvly-dev-test-secret", "test query")
        assertEquals("Bearer tvly-dev-test-secret", request.authorization)
        assertFalse(request.legacyBodyAuth)
        assertFalse(JSONObject(request.body).has("api_key"))
    }

}
