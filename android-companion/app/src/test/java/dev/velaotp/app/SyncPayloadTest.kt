package dev.velaotp.app

import dev.velaotp.app.model.TotpEntry
import dev.velaotp.app.sync.SyncPayload
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPayloadTest {
    private val entry = TotpEntry(
        id = "a5d4615a277cf8c3",
        issuer = "GitHub",
        account = "me@example.com",
        secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
        algorithm = "SHA1",
        digits = 6,
        period = 30,
        category = "开发",
        pinned = true
    )

    @Test
    fun encodesProtocolV1Shape() {
        val json = JSONObject(SyncPayload.encode(listOf(entry), sentAt = 1700000000000L))
        assertEquals("velaotp.sync", json.getString("type"))
        assertEquals(1, json.getInt("version"))
        assertEquals(1700000000000L, json.getLong("sentAt"))
        assertEquals("replace", json.getString("mode"))
        val items = json.getJSONArray("items")
        assertEquals(1, items.length())
        val first = items.getJSONObject(0)
        assertEquals("a5d4615a277cf8c3", first.getString("id"))
        assertEquals("GitHub", first.getString("issuer"))
        assertEquals("me@example.com", first.getString("account"))
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", first.getString("secret"))
        assertEquals("SHA1", first.getString("algorithm"))
        assertEquals(6, first.getInt("digits"))
        assertEquals(30, first.getInt("period"))
        assertEquals("开发", first.getString("category"))
        assertTrue(first.getBoolean("pinned"))
    }

    @Test
    fun escapesSpecialCharacters() {
        val tricky = entry.copy(issuer = "A\"B\\C\nD", account = "tab\there")
        val parsed = JSONObject(SyncPayload.encode(listOf(tricky), sentAt = 1L))
        val first = parsed.getJSONArray("items").getJSONObject(0)
        assertEquals("A\"B\\C\nD", first.getString("issuer"))
        assertEquals("tab\there", first.getString("account"))
    }

    @Test
    fun encodesEmptyListAndClear() {
        val empty = JSONObject(SyncPayload.encode(emptyList(), sentAt = 1L))
        assertEquals(0, empty.getJSONArray("items").length())
        val clear = JSONObject(SyncPayload.encodeClear(sentAt = 2L, includePin = true))
        assertEquals("velaotp.clear", clear.getString("type"))
        assertEquals(1, clear.getInt("version"))
        assertTrue(clear.getBoolean("includePin"))
        assertFalse(JSONObject(SyncPayload.encodeClear(sentAt = 2L)).getBoolean("includePin"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMoreThan200Items() {
        SyncPayload.encode(List(201) { entry.copy(id = "id$it") }, sentAt = 1L)
    }
}
