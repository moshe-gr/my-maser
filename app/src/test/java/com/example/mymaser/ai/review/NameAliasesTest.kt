package com.example.mymaser.ai.review

import org.junit.Assert.assertEquals
import org.junit.Test

class NameAliasesTest {

    private val full = (1..MAX_ALIASES).associate { "document $it" to "name $it" }

    @Test
    fun `undo brings back the names that new ones pushed out`() {
        val added = mapOf("new 1" to "a", "new 2" to "b")
        val after = aliasesWith(full, added)
        assertEquals(MAX_ALIASES, after.size)
        assertEquals(setOf("document 1", "document 2"), full.keys - after.keys)

        val restored = aliasesWithout(after, added, aliasesToRestore(full, added, after))
        // In the same order too, as the oldest go first the next time.
        assertEquals(full.toList(), restored.toList())
    }

    @Test
    fun `undo brings back a replaced name and forgets a new one`() {
        val before = mapOf("same" to "kept", "x" to "old", "y" to "other")
        // One entry was saved under a name already remembered for it.
        val added = mapOf("same" to "kept", "x" to "changed", "z" to "new")
        val after = aliasesWith(before, added)
        assertEquals(before + added, after)
        val previous = aliasesToRestore(before, added, after)
        assertEquals(before, aliasesWithout(after, added, previous))
    }

    @Test
    fun `undo keeps a name remembered since`() {
        val added = mapOf("new" to "a")
        val after = aliasesWith(full, added)
        val since = aliasesWith(after, mapOf("document 1" to "chosen since"))
        val restored = aliasesWithout(since, added, aliasesToRestore(full, added, after))
        assertEquals("chosen since", restored["document 1"])
        assertEquals(null, restored["new"])
        // As one of the newest, so the next ones push out others first.
        val later = aliasesWith(restored, mapOf("later 1" to "b", "later 2" to "c"))
        assertEquals("chosen since", later["document 1"])
        assertEquals(null, later["document 3"])

        // The same names given anew, one replaced and one kept from before the save.
        val before = mapOf("x" to "old")
        val saved = mapOf("x" to "changed", "z" to "new")
        val changed = aliasesWith(before, saved)
        val again = aliasesWith(changed, mapOf("x" to "mine", "z" to "newer"))
        val previous = aliasesToRestore(before, saved, changed)
        assertEquals(mapOf("x" to "mine", "z" to "newer"), aliasesWithout(again, saved, previous))
    }
}
