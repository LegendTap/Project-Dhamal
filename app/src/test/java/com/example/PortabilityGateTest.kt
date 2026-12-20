package com.example

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Static portability & FPP minimalism gate:
 * 1. Zero android.* / Filament imports in pure-Kotlin world packages.
 * 2. Zero forbidden floating-point trig/sqrt/hypot in pure-Kotlin world packages.
 * 3. Zero post-Java-11 APIs (Math.multiplyHigh, HexFormat) or Random/nanoTime in generation paths.
 * 4. Zero bodycam/stamina regressions in MainActivity, GameSessionManager, strings.xml, SectorMapOverlay.
 */
class PortabilityGateTest {

    private val purePackageDirs = listOf(
        "src/main/java/com/example/world/blueprint",
        "src/main/java/com/example/world/state",
        "src/main/java/com/example/world/infra",
        "src/main/java/com/example/world/query",
        "src/main/java/com/example/world/topology",
        "src/main/java/com/example/world/streaming"
    )

    @Test
    fun testPurePackagesHaveZeroAndroidFilamentOrForbiddenCalls() {
        val forbiddenRegexes = listOf(
            Regex("""^\s*import\s+android\."""),
            Regex("""^\s*import\s+com\.google\.android\.filament\."""),
            Regex("""\bMath\.multiplyHigh\b"""),
            Regex("""\bHexFormat\b"""),
            Regex("""\bkotlin\.math\.(sin|cos|tan|atan2?|sqrt|hypot)\b"""),
            Regex("""\bMath\.(sin|cos|tan|atan2?|sqrt|hypot)\b"""),
            Regex("""\bkotlin\.random\.Random\b"""),
            Regex("""\bMath\.random\b"""),
            Regex("""\bSystem\.nanoTime\b"""),
            Regex("""assets/"""),
            Regex("""\.glb\b"""),
            Regex("""\bMetroTrainAssetCache\b"""),
            Regex("""\bMetroAssetCache\b"""),
            Regex("""\bMetroKit\b"""),
            Regex("""Metro\.glb\b"""),
            Regex("""test_modular\.glb\b"""),
            Regex("""\bTestModularAssetCache\b"""),
            Regex("""\bTestModularLayout\b"""),
            Regex("""\bTestModularPreviewRenderer\b"""),
            Regex("""world\.render\b"""),
            Regex("""\bASSET_ALLOWLIST\b""")
        )
        val violations = ArrayList<String>()
        var filesScanned = 0

        for (rel in purePackageDirs) {
            val dir = File(rel)
            if (!dir.exists()) continue
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
                filesScanned++
                file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                    val trimmed = line.trim()
                    if (trimmed.startsWith("//") || trimmed.startsWith("*")) return@forEachIndexed
                    for (rx in forbiddenRegexes) {
                        if (rx.containsMatchIn(line)) {
                            violations.add("${file.path}:${idx + 1} matches ${rx.pattern}: $trimmed")
                        }
                    }
                }
            }
        }
        assertTrue("Expected to scan pure world packages", filesScanned >= 8)
        assertTrue("Portability violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    @Test
    fun testMinimalistFppAndNoStaminaLockPreserved() {
        val guardedFiles = listOf(
            "src/main/java/com/example/MainActivity.kt",
            "src/main/java/com/example/game/GameSessionManager.kt",
            "src/main/java/com/example/game/SectorMapOverlay.kt",
            "src/main/res/values/strings.xml"
        )
        val forbiddenTokens = listOf("BODYCAM", "bodycam", "hud_rec_label", "scanline", "stamina", "exhausted")
        val hits = ArrayList<String>()
        for (rel in guardedFiles) {
            val file = File(rel)
            assertTrue("Missing guarded file $rel", file.exists())
            file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                for (tok in forbiddenTokens) {
                    if (line.contains(tok)) {
                        hits.add("$rel:${idx + 1} contains '$tok'")
                    }
                }
            }
        }
        assertTrue("FPP/minimalism lock violated:\n${hits.joinToString("\n")}", hits.isEmpty())
    }
}
