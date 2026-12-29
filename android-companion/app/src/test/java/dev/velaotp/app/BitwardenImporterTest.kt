package dev.velaotp.app

import dev.velaotp.app.data.BitwardenImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BitwardenImporterTest {
    private val secretA = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    private val secretB = "JBSWY3DPEHPK3PXP3HI7K4QN6FZ5C2TA"

    private val exportJson = """
        {
          "encrypted": false,
          "folders": [{"id": "f1", "name": "开发"}],
          "items": [
            {
              "type": 1, "name": "GitHub", "folderId": "f1", "favorite": true,
              "login": {
                "username": "me@example.com",
                "totp": "otpauth://totp/GitHub:me%40example.com?secret=$secretA&issuer=GitHub&algorithm=SHA1&digits=6&period=30"
              }
            },
            {
              "type": 1, "name": "Cloud",
              "login": {
                "username": "ops@corp",
                "totp": "otpauth://totp/ops%40corp?secret=$secretB&issuer=Cloud&algorithm=sha256&digits=8&period=60"
              }
            },
            {"type": 1, "name": "Bare", "login": {"username": "alice", "totp": "$secretA"}},
            {"type": 2, "name": "a note", "notes": "no totp"},
            {"type": 1, "name": "OnlyPass", "login": {"username": "x", "password": "y"}},
            {
              "type": 1, "name": "BadAlg",
              "login": {"totp": "otpauth://totp/BadAlg:x?secret=$secretA&algorithm=MD5"}
            },
            {
              "type": 1, "name": "Dupe",
              "login": {"totp": "otpauth://totp/GitHub:me%40example.com?secret=$secretA&issuer=GitHub"}
            }
          ]
        }
    """.trimIndent()

    @Test
    fun importsValidEntriesAndSkipsInvalidOnes() {
        val result = BitwardenImporter.importJson(exportJson)
        assertEquals(listOf("GitHub", "Cloud", "Bare"), result.entries.map { it.issuer })

        val github = result.entries[0]
        assertEquals("开发", github.category)
        assertTrue(github.pinned)
        assertEquals("a5d4615a277cf8c3", github.id)

        val cloud = result.entries[1]
        assertEquals("SHA256", cloud.algorithm)
        assertEquals(8, cloud.digits)
        assertEquals(60, cloud.period)
        assertEquals("默认", cloud.category)

        val bare = result.entries[2]
        assertEquals("Bare", bare.issuer)
        assertEquals("alice", bare.account)
        assertEquals(secretA, bare.secret)
        assertEquals("SHA1", bare.algorithm)

        assertEquals(2, result.skipped.size)
        assertTrue(result.skipped.any { it.startsWith("BadAlg") })
        assertTrue(result.skipped.any { it.startsWith("Dupe") })
    }

    @Test
    fun rejectsEncryptedExport() {
        val failed = try {
            BitwardenImporter.importJson("{\"encrypted\": true, \"items\": []}")
            false
        } catch (e: BitwardenImporter.ImportException) {
            e.message!!.contains("加密")
        }
        assertTrue(failed)
    }

    @Test
    fun rejectsInvalidJson() {
        val failed = try {
            BitwardenImporter.importJson("{not json")
            false
        } catch (_: BitwardenImporter.ImportException) {
            true
        }
        assertTrue(failed)
    }

    @Test
    fun importLinesHandlesBlankCommentsAndBadLines() {
        val text = buildString {
            appendLine("# comment")
            appendLine()
            appendLine("otpauth://totp/One:a?secret=$secretA")
            appendLine("not a uri")
            appendLine("otpauth://totp/One:a?secret=$secretA")
            append("otpauth://totp/Two:b?secret=$secretB&digits=8")
        }
        val result = BitwardenImporter.importLines(text)
        assertEquals(listOf("One", "Two"), result.entries.map { it.issuer })
        assertEquals(2, result.skipped.size) // bad line + duplicate
    }

    @Test
    fun mergeReplacesSameIdAndKeepsOthers() {
        val first = BitwardenImporter.importJson(exportJson).entries
        val updated = listOf(first[0].copy(pinned = false, category = "个人"))
        val merged = BitwardenImporter.merge(first, updated)
        assertEquals(3, merged.size)
        assertFalse(merged.first { it.id == first[0].id }.pinned)
        assertEquals("个人", merged.first { it.id == first[0].id }.category)
    }
}
