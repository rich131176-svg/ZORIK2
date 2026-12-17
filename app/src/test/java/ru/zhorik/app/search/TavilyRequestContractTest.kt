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
        assertTrue(request.authorization.startsWith("Bearer "))
        assertFalse(request.body.contains("Authorization"))
    }
}
