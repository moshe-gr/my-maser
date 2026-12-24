package com.example.mymaser.finance.data

import java.io.File
import java.io.IOException

/**
 * Keeps the files called [names] of [directory] out of the way while others take their place, until
 * it's known which of them stay. The app may be stopped at any point: each step is a rename, and
 * the name of the folder the files are in tells [recover] what is left to do.
 */
internal class SetAside(private val directory: File, private val names: List<String>) {

    /** Nothing new is in place yet, or no longer is. */
    private val moving = File(directory, "finance-moving")
    private val aside = File(directory, "finance-aside")

    /** Given up on. */
    private val done = File(directory, "finance-done")

    fun setAside() {
        recover()
        if (!moving.mkdir()) throw IOException("No folder")
        names.forEach { move(File(directory, it), File(moving, it)) }
        move(moving, aside)
    }

    /** Puts the files back in place of whatever took it, if any are aside. */
    fun recover() {
        if (aside.exists()) {
            names.map { File(directory, it) }.forEach {
                if (it.exists() && !it.delete()) throw IOException("Couldn't delete")
            }
            move(aside, moving)
        }
        if (moving.exists()) {
            names.forEach { move(File(moving, it), File(directory, it)) }
            moving.delete()
        }
        done.deleteRecursively()
    }

    /** Deletes the files that were set aside. */
    fun forget() {
        move(aside, done)
        done.deleteRecursively()
    }

    /** Deletes them wherever they are. */
    fun deleteAll() {
        listOf(moving, aside, done).forEach { it.deleteRecursively() }
    }

    private fun move(from: File, to: File) {
        if (from.exists() && !from.renameTo(to)) throw IOException("Couldn't move")
    }
}
