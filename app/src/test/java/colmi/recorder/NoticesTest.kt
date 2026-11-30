package colmi.recorder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The license and notices the About card shows: the same text as the repository's files, readable on a phone. */
class NoticesTest {
    /** The repository root: the first folder at or above the working folder that holds LICENSE (tests run in app/). */
    private fun root(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "LICENSE").isFile) d = d.parentFile
        return d ?: throw AssertionError("LICENSE not found above ${File("").absolutePath}")
    }

    private fun app(r: File) = if (File(r, "app/src").isDirectory) File(r, "app") else r

    /** A file's text with its line endings made LF (a Windows checkout may turn either copy into CRLF). */
    private fun text(f: File): String = f.readText().replace("\r\n", "\n")

    @Test fun theAppShipsTheRepositoryTexts() {
        val r = root()
        //res/raw holds copies: after a change to LICENSE or THIRD_PARTY_NOTICES.md, copy it again
        assertEquals("res/raw/license.txt differs from LICENSE",
            text(File(r, "LICENSE")), text(File(app(r), "src/main/res/raw/license.txt")))
        assertEquals("res/raw/contributors.md differs from CONTRIBUTORS.md",
            text(File(r, "CONTRIBUTORS.md")), text(File(app(r), "src/main/res/raw/contributors.md")))
        assertEquals("res/raw/third_party_notices.md differs from THIRD_PARTY_NOTICES.md",
            text(File(r, "THIRD_PARTY_NOTICES.md")), text(File(app(r), "src/main/res/raw/third_party_notices.md")))
    }

    @Test fun theRealTextsRead() {
        val r = root()
        val license = Notices.unwrap(File(r, "LICENSE").readText())
        assertTrue(license.startsWith("Copyright (c) 2026 Jovdat Babazade. All rights reserved."))
        for (name in listOf("Wesley Ellis", "Edge Impulse Inc.", "Devan Metz", "atc1441"))
            assertTrue("the license names $name", license.contains(name))
        //list items stay on their own lines; wrapped lines are joined
        val lines = license.split('\n')
        assertTrue(lines.any { it.startsWith("  a. Wesley Ellis, colmi_r02_client (https://github.com/tahnok/colmi_r02_client).") })
        assertTrue(lines.any { it.startsWith("  c. Republish,") && it.endsWith("It may not hold or release an APK or a firmware image.") })
        val notices = Notices.plain(File(r, "THIRD_PARTY_NOTICES.md").readText())
        assertTrue(notices.startsWith("Third-party notices\n\n"))
        assertTrue(notices.contains("\n• JetBrains Java Annotations 13.0"))
        //the Apache header lines stay apart
        assertTrue(notices.contains("\n\nApache License\n\nVersion 2.0, January 2004\n\n"))
        assertFalse(notices.contains("|"))
    }

    @Test fun unwrapJoinsParagraphsAndKeepsItems() {
        val t = "1. Title\n\nOne line\nwraps here.\n\nNo person may:\n\n  a. first;\n  b. second,\n     goes on;\n"
        assertEquals("1. Title\n\nOne line wraps here.\n\nNo person may:\n\n  a. first;\n  b. second, goes on;", Notices.unwrap(t))
        assertEquals("", Notices.unwrap(""))
        assertEquals("a b", Notices.unwrap("a\r\nb"))
    }

    @Test fun plainTurnsTablesIntoItems() {
        val md = "# Notices\n\nIntro\ntext.\n\n| Source | License | Used for |\n|---|---|---|\n| A `x` | MIT | **cmds** |\n| B | BSD | ring |\n\n## Tail\nEnd."
        assertEquals("Notices\n\nIntro text.\n\n• A x\n   License: MIT\n   Used for: cmds\n\n• B\n   License: BSD\n   Used for: ring\n\nTail\n\nEnd.",
            Notices.plain(md))
    }
}
