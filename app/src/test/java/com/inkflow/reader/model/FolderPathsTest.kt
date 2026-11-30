package com.inkflow.reader.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderPathsTest {

    @Test
    fun normalizeAndSanitizeHandlesMultiLevelPaths() {
        assertEquals("", FolderPaths.normalize(""))
        assertEquals("", FolderPaths.normalize("  /  / "))
        assertEquals("漫畫收藏/海賊王", FolderPaths.normalize(" /漫畫收藏//海賊王/ "))
        assertEquals("AC／DC", FolderPaths.sanitizeSegmentName("AC/DC"))
        assertEquals("", FolderPaths.sanitizeSegmentName(".."))
    }

    @Test
    fun ancestorsParentAndNameWorkForNestedHierarchy() {
        val nested = "漫畫/少年/海賊王"
        assertEquals(listOf("漫畫", "漫畫/少年", "漫畫/少年/海賊王"), FolderPaths.ancestorsAndSelf(nested))
        assertEquals("漫畫/少年", FolderPaths.parentOf(nested))
        assertEquals("漫畫", FolderPaths.parentOf("漫畫/少年"))
        assertEquals("", FolderPaths.parentOf("漫畫"))
        assertEquals("海賊王", FolderPaths.nameOf(nested))
        assertEquals(3, FolderPaths.depthOf(nested))
        assertEquals(0, FolderPaths.depthOf(""))
    }

    @Test
    fun rewritePrefixSupportsRenameMoveAndDissolve() {
        // Rename intermediate folder
        assertEquals(
            "漫畫/熱血漫/海賊王",
            FolderPaths.rewritePrefix("漫畫/少年/海賊王", "漫畫/少年", "漫畫/熱血漫")
        )
        // Dissolve intermediate folder -> promote children to parent
        assertEquals(
            "漫畫/海賊王",
            FolderPaths.rewritePrefix("漫畫/少年/海賊王", "漫畫/少年", "漫畫")
        )
        assertEquals(
            "漫畫",
            FolderPaths.rewritePrefix("漫畫/少年", "漫畫/少年", "漫畫")
        )
        // Dissolve top-level folder -> promote children to root
        assertEquals(
            "海賊王",
            FolderPaths.rewritePrefix("少年/海賊王", "少年", "")
        )
        assertEquals(
            "",
            FolderPaths.rewritePrefix("少年", "少年", "")
        )
        // Unrelated folder with similar prefix must not be rewritten
        assertEquals(
            "少年漫畫/火影",
            FolderPaths.rewritePrefix("少年漫畫/火影", "少年", "")
        )
    }

    @Test
    fun containmentChecksPreventPrefixCollisionAndCycles() {
        assertTrue(FolderPaths.isInsideOrEqual("漫畫/少年", "漫畫/少年"))
        assertTrue(FolderPaths.isInsideOrEqual("漫畫/少年/第一部", "漫畫/少年"))
        assertFalse(FolderPaths.isInsideOrEqual("漫畫/少年漫", "漫畫/少年"))

        assertTrue(FolderPaths.isStrictDescendant("漫畫/少年/第一部", "漫畫/少年"))
        assertFalse(FolderPaths.isStrictDescendant("漫畫/少年", "漫畫/少年"))
    }
}
