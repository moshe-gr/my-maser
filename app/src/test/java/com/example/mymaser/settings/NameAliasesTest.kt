package com.example.mymaser.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class NameAliasesTest {

    private val full = (1..MAX_ALIASES).associate { "document $it" to "name $it" }

    /** What [aliasesWith] lost of [before], as rememberNameAliases returns it. */
    private fun lost(before: Map<String, String>, after: Map<String, String>) =
        before.filter { [key, name] -> after[key] != name }

    @Test
    fun `undo brings back the names that new ones pushed out`() {
        val added = mapOf("new 1" to "a", "new 2" to "b")
        val after = aliasesWith(full, added)
        assertEquals(MAX_ALIASES, after.size)
        assertEquals(setOf("document 1", "document 2"), full.keys - after.keys)

        val restored = aliasesWithout(after, added.keys, lost(full, after))
        // In the same order too, as the oldest go first the next time.
        assertEquals(full.toList(), restored.toList())
    }

    @Test
    fun `undo brings back a replaced name and forgets a new one`() {
        val before = mapOf("x" to "old", "y" to "other")
        val added = mapOf("x" to "changed", "z" to "new")
        val after = aliasesWith(before, added)
        assertEquals(mapOf("x" to "changed", "y" to "other", "z" to "new"), after)
        assertEquals(before, aliasesWithout(after, added.keys, lost(before, after)))
    }

    @Test
    fun `undo keeps a name remembered since`() {
        val added = mapOf("new" to "a")
        val after = aliasesWith(full, added)
        val since = aliasesWith(after, mapOf("document 1" to "chosen since"))
        val restored = aliasesWithout(since, added.keys, lost(full, after))
        assertEquals("chosen since", restored["document 1"])
        assertEquals(null, restored["new"])
    }
}
