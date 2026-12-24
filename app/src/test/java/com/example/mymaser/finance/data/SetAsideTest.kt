package com.example.mymaser.finance.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SetAsideTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val names = listOf("a.db", "a.db-wal", "a.key")
    private val directory get() = folder.root
    private val files get() = SetAside(directory, names)

    private fun put(name: String, text: String) = File(directory, name).writeText(text)

    /** What's in place now, with nothing else beside it. */
    private fun content() = directory.listFiles().orEmpty().associate { it.name to it.readText() }

    private val old = mapOf("a.db" to "old", "a.key" to "old key", "other" to "x")

    @Before
    fun fill() = old.forEach { [name, text] -> put(name, text) }

    @Test
    fun `the old files come back in place of the new ones`() {
        files.setAside()
        assertTrue(names.none { File(directory, it).exists() })
        names.forEach { put(it, "new") }
        files.recover()
        assertEquals(old, content())
        files.recover()
        assertEquals(old, content())
    }

    @Test
    fun `once forgotten the new ones stay`() {
        files.setAside()
        put("a.db", "new")
        files.forget()
        files.recover()
        assertEquals(mapOf("a.db" to "new", "other" to "x"), content())
    }

    @Test
    fun `stopping halfway loses nothing`() {
        // While setting aside: some were moved, and nothing new was made.
        val moving = File(directory, "finance-moving").apply { mkdir() }
        File(directory, "a.db").renameTo(File(moving, "a.db"))
        files.recover()
        assertEquals(old, content())

        // While putting back: one is in its place already, and must not be taken for a new one.
        files.setAside()
        File(directory, "finance-aside").renameTo(moving)
        File(moving, "a.key").renameTo(File(directory, "a.key"))
        files.recover()
        assertEquals(old, content())
    }

    @Test
    fun `deleting everything takes what was set aside too`() {
        files.setAside()
        files.deleteAll()
        files.recover()
        assertEquals(mapOf("other" to "x"), content())
    }
}
