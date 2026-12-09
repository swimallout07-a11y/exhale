/*
 * Exhale Project Original (2026)
 * ozyern (github.com/ozyern)
 * Licensed Under GPL-3.0 | see git history for contributors
 */

package com.ozyern.exhale.utils

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

/**
 * Title order for the on-device library.
 *
 * SQLite's `COLLATE NOCASE` only folds ASCII, so ordering in the database put Japanese titles by raw
 * code point: kana and kanji ended up wherever their code points fell, and full-width or half-width
 * Latin landed in the middle of them. This sorts the way the alphabet rail expects instead:
 * digits first, then A-Z, then everything else, with kana in gojuon order and kanji in the
 * Japanese collator's (reading-based) order. Leading punctuation is ignored, so "(Intro)" files under I.
 */
object TitleOrdering {
    private const val DIGIT = 0
    private const val LATIN = 1
    private const val OTHER = 2

    /**
     * The text a title is filed under: width-folded, katakana turned to hiragana, leading punctuation and
     * spaces dropped, and a leading accented Latin letter reduced to its base letter.
     */
    fun sectionTitle(title: String): String {
        val folded = foldKana(Normalizer.normalize(title, Normalizer.Form.NFKC))
        val start = folded.indexOfFirst { it.isLetterOrDigit() }
        if (start < 0) return ""
        val trimmed = folded.substring(start)
        val first = trimmed[0]
        if (first.code < 0x80 || Character.UnicodeScript.of(first.code) != Character.UnicodeScript.LATIN) return trimmed
        val base = Normalizer.normalize(first.toString(), Normalizer.Form.NFD).first()
        return base + trimmed.substring(1)
    }

    private fun foldKana(text: String): String {
        if (text.none { it in 'ァ'..'ヶ' }) return text
        return buildString(text.length) {
            for (c in text) append(if (c in 'ァ'..'ヶ') c - 0x60 else c)
        }
    }

    private fun bucketOf(filed: String): Int {
        val first = filed.firstOrNull() ?: return OTHER
        return when {
            first.isDigit() -> DIGIT
            first in 'a'..'z' || first in 'A'..'Z' -> LATIN
            else -> OTHER
        }
    }

    /**
     * Orders [this] by the title [titleOf] gives, then by [thenOf] (an artist, say) when two titles file
     * the same. Keys are built once per item, so sorting a few thousand rows stays cheap.
     */
    fun <T> List<T>.sortedByTitle(titleOf: (T) -> String, thenOf: ((T) -> String)? = null): List<T> {
        if (size < 2) return this
        val collator = Collator.getInstance(Locale.JAPAN).apply { strength = Collator.PRIMARY }
        class Keyed(val item: T, val bucket: Int, val key: java.text.CollationKey, val then: java.text.CollationKey?)

        val keyed = map { item ->
            val filed = sectionTitle(titleOf(item))
            Keyed(
                item = item,
                bucket = bucketOf(filed),
                key = collator.getCollationKey(filed),
                then = thenOf?.let { collator.getCollationKey(sectionTitle(it(item))) },
            )
        }
        return keyed
            .sortedWith(
                Comparator<Keyed> { a, b ->
                    val byBucket = a.bucket.compareTo(b.bucket)
                    if (byBucket != 0) return@Comparator byBucket
                    val byKey = a.key.compareTo(b.key)
                    if (byKey != 0) return@Comparator byKey
                    if (a.then != null && b.then != null) a.then.compareTo(b.then) else 0
                },
            )
            .map { it.item }
    }
}
