package ru.zhorik.app.search

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TavilyMcpParserTest {
    @Test
    fun parsesJsonRpcResponseFromJson() {
        val response = parseMcpJsonRpcResponse("""{"jsonrpc":"2.0","id":2,"result":{"ok":true}}""")
        assertNotNull(response)
        assertTrue(response!!.has("result"))
    }

    @Test
    fun parsesJsonRpcResponseFromSse() {
        val response = parseMcpJsonRpcResponse("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{}}\n\n")
        assertNotNull(response)
        assertTrue(response!!.has("result"))
    }

    @Test
    fun ignoresSseNotificationsWithoutResult() {
        assertEquals(null, parseMcpJsonRpcResponse("event: message\ndata: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/progress\"}\n\n"))
    }

    @Test
    fun mapsStructuredSearchResults() {
        val response = JSONObject("""{"jsonrpc":"2.0","id":2,"result":{"structuredContent":{"results":[{"title":"Example","url":"https://example.com","published_date":"2026-12-17","content":"Body"}]}}}""")
        val hits = parseMcpSearchHits(response)
        assertEquals(1, hits.size)
        assertEquals("Example", hits[0].title)
        assertEquals("https://example.com", hits[0].url)
        assertEquals("Body", hits[0].text)
    }

    @Test
    fun mapsTextContentJsonSearchResults() {
        val response = JSONObject("""{"jsonrpc":"2.0","id":2,"result":{"content":[{"type":"text","text":"{\"results\":[{\"title\":\"Example\",\"url\":\"https://example.com\",\"content\":\"Body\"}]}"}]}}""")
        val hits = parseMcpSearchHits(response)
        assertEquals(1, hits.size)
        assertEquals("Example", hits[0].title)
    }
}

    @Test
    fun parsesOfficialFormattedMcpResults() {
        val formatted = """Detailed Results:

Title: First result
URL: https://example.com/one
Content: First snippet.

Title: Second result
URL: https://example.com/two
Content: Second snippet."""
        val hits = parseFormattedMcpResults(formatted)
        assertEquals(2, hits.size)
        assertEquals("First result", hits[0].title)
        assertEquals("https://example.com/two", hits[1].url)
    }
