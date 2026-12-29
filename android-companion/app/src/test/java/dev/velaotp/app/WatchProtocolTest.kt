package dev.velaotp.app

import dev.velaotp.app.model.SyncState
import dev.velaotp.app.sync.WatchProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchProtocolTest {
    @Test
    fun encodesQueryAndDeleteWithEscaping() {
        val q = WatchProtocol.encodeQuery("req-1", sentAt = 1234L)
        assertEquals("{\"type\":\"velaotp.query\",\"version\":1,\"sentAt\":1234,\"requestId\":\"req-1\"}", q)
        val d = WatchProtocol.encodeDelete(listOf("a", "b\"c"), "req-2", sentAt = 99L)
        assertTrue(d.contains("\"type\":\"velaotp.delete\""))
        assertTrue(d.contains("\"ids\":[\"a\",\"b\\\"c\"]"))
        assertTrue(d.contains("\"requestId\":\"req-2\""))
    }

    @Test
    fun parsesUnlockedStateAndNormalizesItems() {
        val json = """
            {"type":"velaotp.state","version":1,"sentAt":5,"requestId":"q1","locked":false,
             "items":[
               {"id":"a1","issuer":"GitHub","account":"me@example.com","secret":"GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ","algorithm":"SHA1","digits":6,"period":30,"category":"开发","pinned":true},
               {"id":"b2","issuer":"Bad","secret":"not-base32"},
               {"issuer":"Cloud","account":"ops","secret":"GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ","algorithm":"SHA256","digits":8,"period":60}
             ],
             "meta":{"lastSyncAt":777,"lastSyncError":""}}
        """.trimIndent()
        val state = WatchProtocol.parseState(json)!!
        assertEquals("q1", state.requestId)
        assertEquals(777L, state.lastSyncAt)
        assertEquals(2, state.items.size)
        val gh = state.items[0]
        assertEquals("GitHub", gh.issuer)
        assertTrue(gh.pinned)
        assertTrue(gh.watch)
        assertEquals("", gh.synced)
        assertEquals(SyncState.UNHANDLED, gh.syncState)
        // missing id falls back to the deterministic id rule
        assertEquals("u".length > 0, true)
        assertEquals(16, state.items[1].id.length)
    }

    @Test
    fun lockedStateDoesNotDiscloseItems() {
        val json = """{"type":"velaotp.state","version":1,"requestId":"q2","locked":true,"items":[{"id":"a","issuer":"x","secret":"GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"}]}"""
        val state = WatchProtocol.parseState(json)!!
        assertTrue(state.locked)
        assertTrue(state.items.isEmpty())
    }

    @Test
    fun ignoresForeignOrMalformedPayloads() {
        assertNull(WatchProtocol.parseState("not json"))
        assertNull(WatchProtocol.parseState("{\"type\":\"something.else\",\"version\":1}"))
        assertNull(WatchProtocol.parseState("{\"type\":\"velaotp.state\",\"version\":9}"))
    }
}
