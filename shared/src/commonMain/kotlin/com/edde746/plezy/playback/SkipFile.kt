package com.edde746.plezy.playback

/** What a player does over a [SkipFileRange]: VideoSkip's handling keywords, [SKIP] when a skip names none. */
enum class SkipHandling { SKIP, AUDIO, VIDEO, BLUR, FAST }

/**
 * One skip of a VideoSkip file ([SkipFile]): from [startSeconds] to [endSeconds], [handling] it as the file says.
 * @param label the skip's second line without its note: the category, the level and the handling as written
 *   ("profanity 3 audio").
 * @param level 1 (a problem for children only) to 3 (for adults too); 1 when the line names none.
 * @param note the text in parentheses, which filters ignore.
 */
data class SkipFileRange(
    val startSeconds: Double,
    val endSeconds: Double,
    val label: String,
    val level: Int,
    val handling: SkipHandling,
    val note: String = "",
)

/**
 * VideoSkip's `.skp` files: plain text, a header (a screenshot's time, a description) and then one skip per block,
 *
 *     0:14:08.27 --> 0:14:14
 *     profanity 3 audio (the word; who found it)
 *
 * The first line is the range, hours and minutes optional. The second names a category, a level 1 to 3 and how to
 * handle it, in any order and any case, each handling keyword by its first three letters as VideoSkip reads them:
 * "audio", "sound", "word" and "speech" silence the sound, "video", "image", "img" and "blank" hide the picture,
 * "blur" and "fast" as they say, and none of them skips the range. A second line with `//` in it switches its skip
 * off. Lines that aren't part of a skip (the header, anything after a skip's second line) are passed over.
 */
object SkipFile {
    private val note = Regex("""\(([^)]*)\)""")
    private val handlings = mapOf(
        "aud" to SkipHandling.AUDIO, "sou" to SkipHandling.AUDIO, "wor" to SkipHandling.AUDIO, "spe" to SkipHandling.AUDIO,
        "vid" to SkipHandling.VIDEO, "ima" to SkipHandling.VIDEO, "img" to SkipHandling.VIDEO, "bla" to SkipHandling.VIDEO,
        "blu" to SkipHandling.BLUR, "fas" to SkipHandling.FAST,
    )

    /** The skips of [text] that are switched on, by start; ranges that end before they start are dropped. */
    fun parse(text: String): List<SkipFileRange> {
        val lines = text.lines()
        val ranges = mutableListOf<SkipFileRange>()
        var index = 0
        while (index < lines.size) {
            val span = span(lines[index])
            index += 1
            if (span == null) continue
            val second = lines.getOrNull(index)?.trim().orEmpty()
            index += 1
            if ("//" in second || !(span.second > span.first)) continue
            val label = second.replace(note, " ").trim().replace(Regex("""\s+"""), " ")
            val words = label.lowercase().split(' ')
            ranges += SkipFileRange(
                startSeconds = span.first,
                endSeconds = span.second,
                label = label,
                level = words.firstNotNullOfOrNull { word -> word.toIntOrNull()?.takeIf { it in 1..3 } } ?: 1,
                handling = words.firstNotNullOfOrNull { handlings[it.take(3)] } ?: SkipHandling.SKIP,
                note = note.find(second)?.groupValues?.get(1)?.trim().orEmpty(),
            )
        }
        return ranges.sortedBy { it.startSeconds }
    }

    private fun span(line: String): Pair<Double, Double>? {
        val parts = line.split("-->")
        if (parts.size != 2) return null
        val start = seconds(parts[0]) ?: return null
        val end = seconds(parts[1]) ?: return null
        return start to end
    }

    /** "1:02:03.46", "2:03.46" or "3.46" in seconds; null for anything else. */
    internal fun seconds(text: String): Double? {
        val parts = text.trim().split(':')
        if (parts.size > 3) return null
        var total = 0.0
        for (part in parts) {
            val value = part.toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() } ?: return null
            total = total * 60 + value
        }
        return total
    }
}
