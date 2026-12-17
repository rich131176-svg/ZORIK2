package ru.zhorik.app.search

import org.junit.Assert.assertEquals
import org.junit.Test

class TavilyErrorParserTest {

    @Test
    fun parsesNestedDetailError() {
        assertEquals(
            "Invalid API key",
            extractTavilyErrorReason("""{"detail":{"error":"Invalid API key"}}""")
        )
    }

    @Test
    fun parsesNestedDetailMessageWhenErrorMissing() {
        assertEquals(
            "Access denied",
            extractTavilyErrorReason("""{"detail":{"message":"Access denied"}}""")
        )
    }

    @Test
    fun parsesTopLevelErrorString() {
        assertEquals(
            "Forbidden",
            extractTavilyErrorReason("""{"error":"Forbidden"}""")
        )
    }

    @Test
    fun parsesTopLevelErrorObject() {
        assertEquals(
            "Plan does not allow this endpoint",
            extractTavilyErrorReason("""{"error":{"message":"Plan does not allow this endpoint"}}""")
        )
    }

    @Test
    fun fallsBackToRawBodyForNonJsonError() {
        assertEquals("proxy error", extractTavilyErrorReason("proxy error"))
    }

    @Test
    fun emptyBodyProducesEmptyReason() {
        assertEquals("", extractTavilyErrorReason(""))
    }
}
