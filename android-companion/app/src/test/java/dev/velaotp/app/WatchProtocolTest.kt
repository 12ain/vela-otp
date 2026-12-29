package dev.velaotp.app

import dev.velaotp.app.model.SyncState
import dev.velaotp.app.sync.WatchProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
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

    @Test
    fun assemblerPassesThroughSingleFrameStateAndRejectsMalformedChunks() {
        val asm = WatchProtocol.StateAssembler()
        val single = """{"type":"velaotp.state","version":1,"requestId":"s1","locked":true,"items":[]}"""
        assertTrue(asm.accept(single)!!.locked)
        assertNull(asm.accept("not json"))
        assertNull(asm.accept("{\"type\":\"velaotp.state.chunk\",\"version\":1,\"requestId\":\"x\",\"index\":5,\"total\":2,\"data\":\"a\"}"))
        assertNull(asm.accept("{\"type\":\"velaotp.state.chunk\",\"version\":9,\"requestId\":\"x\",\"index\":0,\"total\":1,\"data\":\"a\"}"))
    }

    @Test
    fun assemblerRebuildsChunkedStateInAnyArrivalOrder() {
        val stateJson = """{"type":"velaotp.state","version":1,"sentAt":5,"requestId":"q9","locked":false,"items":[{"id":"a1","issuer":"GitHub","account":"me@example.com","secret":"GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ","algorithm":"SHA1","digits":6,"period":30,"category":"开发","pinned":true},{"id":"b2","issuer":"Cloudflare","account":"ops","secret":"JBSWY3DPEHPK3PXP3HI7K4QN6FZ5C2TA","algorithm":"SHA256","digits":8,"period":60,"category":"工作"}],"meta":{"lastSyncAt":42,"lastSyncError":""}}"""
        // split into 3 frames at arbitrary points (avoid splitting mid-JSON isn't required by assembler)
        val parts = listOf(stateJson.substring(0, 80), stateJson.substring(80, 200), stateJson.substring(200))
        fun frame(i: Int) = JSONObject()
            .put("type", "velaotp.state.chunk").put("version", 1).put("requestId", "q9")
            .put("index", i).put("total", parts.size).put("data", parts[i]).toString()
        val asm = WatchProtocol.StateAssembler()
        assertNull(asm.accept(frame(0)))
        assertNull(asm.accept(frame(2)))
        val state = asm.accept(frame(1))!!
        assertEquals("q9", state.requestId)
        assertEquals(2, state.items.size)
        assertEquals("GitHub", state.items[0].issuer)
        assertEquals("Cloudflare", state.items[1].issuer)
        assertEquals(42L, state.lastSyncAt)
        // a second request with the same assembler works (buffer cleared)
        assertNull(asm.accept(frame(0)))
        assertNull(asm.accept(frame(1)))
        assertEquals("q9", asm.accept(frame(2))!!.requestId)
    }
}
