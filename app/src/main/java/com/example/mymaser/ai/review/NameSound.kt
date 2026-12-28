package com.example.mymaser.ai.review

import com.example.mymaser.history.nameKey

/** Fewer consonants than this fit too many names to say anything. */
private const val MIN_SOUNDS = 3

/** From this many consonants on, one of them may differ, as the same name is spelled many ways. */
private const val MIN_SOUNDS_FOR_DIFFERENCE = 4

private const val MAX_ALIKE = 3

/**
 * Letters to the consonant they usually stand for, the same in Hebrew and English. Vowels and the
 * letters that often are one aren't in it. Two English letters for one sound come first.
 */
private val SOUNDS: List<Pair<String, String>> = listOf(
    "tz" to "Z", "ts" to "Z", "sh" to "S", "ch" to "K", "kh" to "K", "ph" to "P", "th" to "T",
    "ck" to "K", "x" to "KS",
    "b" to "B", "v" to "B", "w" to "B", "g" to "G", "j" to "G", "d" to "D", "z" to "Z",
    "s" to "S", "k" to "K", "q" to "K", "c" to "K", "t" to "T", "l" to "L", "m" to "M",
    "n" to "N", "r" to "R", "p" to "P", "f" to "P",
    "ב" to "B", "ג" to "G", "ד" to "D", "ז" to "Z", "צ" to "Z", "ץ" to "Z", "ס" to "S",
    "ש" to "S", "ח" to "K", "כ" to "K", "ך" to "K", "ק" to "K", "ט" to "T", "ת" to "T",
    "ל" to "L", "מ" to "M", "ם" to "M", "נ" to "N", "ן" to "N", "ר" to "R", "פ" to "P",
    "ף" to "P"
)

/** A name's consonants, close for יד אליעזר and Yad Eliezer. Doubled ones count once. */
internal fun soundKey(name: String): String {
    val text = searchKey(name)
    val sounds = StringBuilder()
    var at = 0
    while (at < text.length) {
        val match = SOUNDS.firstOrNull { text.startsWith(it.first, at) }
        val sound = match?.second.orEmpty()
        if (sound.isNotEmpty() && !sounds.endsWith(sound)) sounds.append(sound)
        at += match?.first?.length ?: 1
    }
    return sounds.toString()
}

/** For דוד and David: ו is usually a vowel, so [soundKey] leaves it out, but it can be a v too. */
private fun soundKeyWithoutV(name: String) = soundKey(name.replace(V_SOUNDS, ""))

private val V_SOUNDS = Regex("[vw]", RegexOption.IGNORE_CASE)

/**
 * The [names] that sound like [name], closest first, to ask the user about: it's too loose to take
 * one for the other without asking.
 */
internal fun alikeNames(name: String, names: List<String>): List<String> {
    val key = soundKey(name)
    if (key.length < MIN_SOUNDS) return emptyList()
    val keyWithoutV = soundKeyWithoutV(name)
    return names.mapNotNull { known ->
        val other = soundKey(known)
        val differences = when {
            other == key -> 0

            other.length >= MIN_SOUNDS && (key in other || other in key) -> 1

            keyWithoutV == soundKeyWithoutV(known) -> 1

            minOf(key.length, other.length) >= MIN_SOUNDS_FOR_DIFFERENCE &&
                differByOne(key, other) -> 2

            else -> return@mapNotNull null
        }
        known to differences
    }.sortedBy { it.second }.map { it.first }.take(MAX_ALIKE)
}

/** From this many consonants on, two names in different alphabets with the same ones are one name. */
private const val MIN_SOUNDS_TO_BE_SURE = 4

private val HEBREW = Regex("[א-ת]")

/**
 * The one of [names] that is [name] in the other alphabet, going by its consonants. Null when
 * another name sounds the same too, as then there's no telling.
 */
internal fun sameSound(name: String, names: List<String>): String? {
    val key = soundKey(name)
    if (key.length < MIN_SOUNDS_TO_BE_SURE) return null
    val isHebrew = HEBREW.containsMatchIn(name)
    return names.distinctBy(::nameKey).filter { soundKey(it) == key }.singleOrNull()
        ?.takeIf { HEBREW.containsMatchIn(it) != isHebrew }
}

/** Whether one letter added, left out or changed turns one of them into the other. */
private fun differByOne(a: String, b: String): Boolean {
    val [short, long] = if (a.length <= b.length) a to b else b to a
    if (long.length - short.length > 1) return false
    val same = short.commonPrefixWith(long).length
    val rest = if (short.length == long.length) short.drop(same + 1) else short.drop(same)
    return rest == long.drop(same + 1)
}
