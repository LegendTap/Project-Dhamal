package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Enforces app/src/main/assets/ASSET_ALLOWLIST.json governance rules (UNI 5v Phase 5A):
 * - Every file under assets/ (except ASSET_ALLOWLIST.json) must appear in the allowlist.
 * - No duplicate, absolute, backslash, or parent-traversal paths.
 * - ACTIVE entries must exist, match exact byte size and SHA-256, and fit budgetBytes.
 * - PENDING entries must have null size/hash and must not be dropped on disk unfinalized.
 * - Total ACTIVE asset bytes must stay within maxTotalActiveBytes.
 */
class AssetAllowlistTest {

    private data class AllowlistEntry(
        val path: String,
        val status: String,
        val owner: String,
        val expectedBytes: Long?,
        val expectedSha256: String?,
        val budgetBytes: Long,
        val sizeBudgetBytes: Long?,
        val purpose: String?,
        val filamentNotes: String?
    )

    private fun parseAllowlist(json: String): Pair<Long, List<AllowlistEntry>> {
        val maxTotalMatch = Regex(""""maxTotalActiveBytes"\s*:\s*(\d+)""").find(json)
            ?: error("Missing maxTotalActiveBytes in ASSET_ALLOWLIST.json")
        val maxTotal = maxTotalMatch.groupValues[1].toLong()

        val assetsArrayMatch = Regex(""""assets"\s*:\s*\[(.*)]""", setOf(RegexOption.DOT_MATCHES_ALL)).find(json)
            ?: error("Missing assets array in ASSET_ALLOWLIST.json")
        val body = assetsArrayMatch.groupValues[1]

        val entries = ArrayList<AllowlistEntry>()
        val objRegex = Regex("""\{([^{}]*)}""", setOf(RegexOption.DOT_MATCHES_ALL))
        for (m in objRegex.findAll(body)) {
            val block = m.groupValues[1]
            fun strField(name: String, required: Boolean = true): String? {
                val fm = Regex(""""$name"\s*:\s*(null|"([^"]*)")""").find(block)
                    ?: if (required) error("Missing field '$name' in allowlist object: $block") else return null
                return if (fm.groupValues[1] == "null") null else fm.groupValues[2]
            }
            fun longField(name: String, required: Boolean = true): Long? {
                val fm = Regex(""""$name"\s*:\s*(null|\d+)""").find(block)
                    ?: if (required) error("Missing numeric field '$name' in allowlist object: $block") else return null
                return if (fm.groupValues[1] == "null") null else fm.groupValues[1].toLong()
            }
            val budget = longField("budgetBytes") ?: error("Allowlist budgetBytes cannot be null")
            val sizeBudget = longField("sizeBudgetBytes", required = false)
            if (sizeBudget != null) {
                assertEquals("sizeBudgetBytes must match budgetBytes", budget, sizeBudget)
            }
            entries.add(
                AllowlistEntry(
                    path = strField("path") ?: error("Allowlist path cannot be null"),
                    status = strField("status") ?: error("Allowlist status cannot be null"),
                    owner = strField("owner") ?: error("Allowlist owner cannot be null"),
                    expectedBytes = longField("expectedBytes"),
                    expectedSha256 = strField("expectedSha256"),
                    budgetBytes = budget,
                    sizeBudgetBytes = sizeBudget,
                    purpose = strField("purpose", required = false),
                    filamentNotes = strField("filamentNotes", required = false)
                )
            )
        }
        return maxTotal to entries
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
    }

    @Test
    fun testAllowlistMatchesAssetsDirectoryAndHashes() {
        val assetsRoot = File("src/main/assets")
        assertTrue("Missing assets directory: ${assetsRoot.path}", assetsRoot.isDirectory)
        val allowlistFile = File(assetsRoot, "ASSET_ALLOWLIST.json")
        assertTrue("Missing ASSET_ALLOWLIST.json", allowlistFile.isFile)

        val (maxTotalActiveBytes, entries) = parseAllowlist(allowlistFile.readText(Charsets.UTF_8))
        assertTrue("Allowlist must declare at least one entry", entries.isNotEmpty())

        val seenPaths = HashSet<String>()
        var totalActiveBytes = 0L

        for (entry in entries) {
            assertFalse("Path must be relative: ${entry.path}", entry.path.startsWith("/"))
            assertFalse("Path must not contain '..': ${entry.path}", entry.path.contains(".."))
            assertFalse("Path must use forward slashes: ${entry.path}", entry.path.contains("\\"))
            assertTrue("Duplicate allowlist path: ${entry.path}", seenPaths.add(entry.path))
            assertTrue("Invalid owner for ${entry.path}", entry.owner.isNotBlank())
            assertTrue("Budget must be positive for ${entry.path}", entry.budgetBytes > 0L)

            val file = File(assetsRoot, entry.path)
            when (entry.status) {
                "ACTIVE" -> {
                    assertNotNull("ACTIVE entry requires expectedBytes: ${entry.path}", entry.expectedBytes)
                    assertNotNull("ACTIVE entry requires expectedSha256: ${entry.path}", entry.expectedSha256)
                    assertTrue("Missing ACTIVE asset on disk: ${entry.path}", file.isFile)
                    val actualBytes = file.length()
                    assertEquals("Byte size mismatch for ${entry.path}", entry.expectedBytes!!, actualBytes)
                    assertTrue(
                        "ACTIVE asset ${entry.path} ($actualBytes B) exceeds budget (${entry.budgetBytes} B)",
                        actualBytes <= entry.budgetBytes
                    )
                    val actualSha = sha256Hex(file)
                    assertEquals("SHA-256 mismatch for ${entry.path}", entry.expectedSha256!!.lowercase(Locale.ROOT), actualSha)
                    totalActiveBytes += actualBytes
                }
                "PENDING" -> {
                    assertNull("PENDING entry must have null expectedBytes: ${entry.path}", entry.expectedBytes)
                    assertNull("PENDING entry must have null expectedSha256: ${entry.path}", entry.expectedSha256)
                    assertFalse(
                        "PENDING asset ${entry.path} exists on disk before being promoted to ACTIVE with SHA-256",
                        file.exists()
                    )
                }
                else -> error("Unknown allowlist status '${entry.status}' for ${entry.path}")
            }
        }

        assertTrue(
            "Total ACTIVE assets ($totalActiveBytes B) exceed maxTotalActiveBytes ($maxTotalActiveBytes B)",
            totalActiveBytes <= maxTotalActiveBytes
        )

        // Recursive scan: every file on disk under assets/ (except ASSET_ALLOWLIST.json) must be allowlisted
        val onDiskFiles = assetsRoot.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(assetsRoot).invariantSeparatorsPath }
            .filter { it != "ASSET_ALLOWLIST.json" }
            .sorted()
            .toList()
        val unlisted = onDiskFiles.filter { it !in seenPaths }
        assertTrue("Unlisted files found in assets/: $unlisted", unlisted.isEmpty())
    }
}
