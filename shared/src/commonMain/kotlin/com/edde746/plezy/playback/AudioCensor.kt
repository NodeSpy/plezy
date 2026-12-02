package com.edde746.plezy.playback

import kotlin.math.roundToLong

/**
 * What plays over a censored range: nothing, or a 1 kHz tone. The tone needs FFmpeg's `aeval` filter, which upstream's
 * mpv builds (mpv-build's `--enable-filter` lists) leave out: on those mpv can't build the audio chain with it. This
 * fork's Apple apps link an FFmpeg that has it (`apple/project.yml`'s MPVKit, NodeSpy/mpv-build); Android, Linux and
 * Windows still take upstream's, so [BLEEP] is for the Apple apps. [SILENCE] takes `volume`, which the Apple builds
 * have either way.
 */
enum class CensorSound { SILENCE, BLEEP }

/** A part of the audio to censor, in the file's own time (mpv's `time-pos`). */
data class CensorRange(val startSeconds: Double, val endSeconds: Double)

/**
 * mpv's `af` entry that plays [sound] over [ranges] (sorted, not overlapping) and the audio as it is everywhere else;
 * empty for no ranges.
 *
 * [CensorSound.SILENCE] is lavfi's `volume` at 0, switched on over the ranges (its timeline, `enable`). A timeline
 * is read once per audio frame, at the frame's start, so a frame that begins just before a range plays whole: each
 * range starts [FRAME_SECONDS] early to take that frame in. Every channel is silenced.
 *
 * [CensorSound.BLEEP] is one lavfi `aeval` expression, evaluated for every sample of every channel:
 *
 * - Where: a track with a center channel (5.1 and wider, where it is the third channel) is censored there only, since
 *   that is where dialogue is mixed and the music and effects around it play on. Any other track is censored on every
 *   channel.
 * - When: by the sample's own timestamp (`t`), so a range lands on the same samples after a seek. The tone's phase
 *   runs on the sample counter (`n`) instead: a file's timestamps wander by up to a millisecond between audio
 *   frames, which is a whole cycle at 1 kHz.
 * - Cost: a sample outside the ranges' whole span, or on a channel that isn't censored, takes one comparison; the
 *   ranges are only gone through inside it. [CensorPlan] keeps the list short.
 *
 * The graph goes to mpv with a length (`%n%`), so its commas and brackets aren't mpv's, and to libavfilter quoted
 * with its commas escaped, as its own graph syntax asks.
 */
fun censorFilter(ranges: List<CensorRange>, sound: CensorSound): String {
    if (ranges.isEmpty()) return ""
    fun between(start: Double, end: Double) = "between(t\\,${decimal(start)}\\,${decimal(end)})"
    if (sound == CensorSound.SILENCE) {
        val on = ranges.joinToString("+") { between(it.startSeconds - FRAME_SECONDS, it.endSeconds) }
        return quoted("volume=volume=0:enable='$on'")
    }
    val gates = ranges.joinToString("+") { between(it.startSeconds, it.endSeconds) }
    val span = between(ranges.first().startSeconds, ranges.last().endSeconds)
    val channel = "(gte(nb_in_channels\\,$CENTER_CHANNELS)*eq(ch\\,$CENTER_INDEX)+lt(nb_in_channels\\,$CENTER_CHANNELS))"
    val tone = "$BLEEP_AMPLITUDE*sin(2*PI*$BLEEP_HZ*n/s)"
    return quoted("aeval=exprs='if($span*$channel\\,if($gates\\,$tone\\,val(ch))\\,val(ch))':c=same")
}

private fun quoted(graph: String) = "lavfi=graph=%${graph.encodeToByteArray().size}%$graph"

/** Longer than an audio frame of any codec as mpv hands it to its filters (AC-3's 32 ms, E-AC-3's and DTS-HD's more). */
internal const val FRAME_SECONDS = 0.05

/** The tone: 1 kHz at -18 dBFS, about where dialogue sits. */
internal const val BLEEP_HZ = 1000
internal const val BLEEP_AMPLITUDE = "0.125"

/** FFmpeg's channel order puts the front center third in 5.1, 6.1 and 7.1; narrower layouts vary, so they go whole. */
internal const val CENTER_CHANNELS = 6
internal const val CENTER_INDEX = 2

/** [seconds] to the millisecond without an exponent ("3723.410"), as a filter expression takes it. */
internal fun decimal(seconds: Double): String {
    val millis = (seconds.coerceAtLeast(0.0) * 1000).roundToLong()
    return "${millis / 1000}.${(millis % 1000).toString().padStart(3, '0')}"
}

/**
 * The filter for one stretch of a video: [filter] ([censorFilter], empty when nothing is left to censor) is right
 * while the position is at or after [fromSeconds] and before [untilSeconds]; outside it, ask the plan again.
 */
data class CensorStep(val filter: String, val fromSeconds: Double, val untilSeconds: Double) {
    fun covers(positionSeconds: Double): Boolean = positionSeconds >= fromSeconds && positionSeconds < untilSeconds
}

/**
 * A video's censored ranges, a few at a time. Every sample inside a filter's span pays for each of its ranges, and a
 * film can have hundreds, so a step carries the next [WINDOW] ranges and is replaced once half of them have played;
 * the ranges around the change are in both filters, so none is missed while mpv swaps them.
 *
 * @param ranges in any order; overlapping and touching ones are joined, empty and backwards ones dropped.
 */
class CensorPlan(ranges: List<CensorRange>, private val sound: CensorSound) {
    val ranges: List<CensorRange> = merged(ranges)

    /** The step for [positionSeconds]: the ranges that haven't ended there, [WINDOW] at most. */
    fun at(positionSeconds: Double): CensorStep {
        val first = ranges.indexOfFirst { it.endSeconds > positionSeconds }
        val from = when {
            first < 0 -> ranges.lastOrNull()?.endSeconds ?: Double.NEGATIVE_INFINITY
            first == 0 -> Double.NEGATIVE_INFINITY
            else -> ranges[first - 1].endSeconds
        }
        if (first < 0) return CensorStep("", from, Double.POSITIVE_INFINITY)
        val window = ranges.subList(first, minOf(first + WINDOW, ranges.size))
        val more = first + WINDOW < ranges.size
        val until = if (more) window[WINDOW / 2 - 1].endSeconds else Double.POSITIVE_INFINITY
        return CensorStep(censorFilter(window, sound), from, until)
    }

    companion object {
        const val WINDOW = 16

        private fun merged(ranges: List<CensorRange>): List<CensorRange> {
            val out = mutableListOf<CensorRange>()
            for (range in ranges.filter { it.endSeconds > it.startSeconds && it.startSeconds.isFinite() && it.endSeconds.isFinite() }
                .sortedBy { it.startSeconds }) {
                val last = out.lastOrNull()
                if (last != null && range.startSeconds <= last.endSeconds) {
                    out[out.lastIndex] = last.copy(endSeconds = maxOf(last.endSeconds, range.endSeconds))
                } else {
                    out += range
                }
            }
            return out
        }
    }
}

/**
 * The ranges of a VideoSkip file ([SkipFile]) to censor: those it silences ([SkipHandling.AUDIO]) at [minimumLevel]
 * or above. Level 1 is the mildest, so a minimum of 1 censors everything and 3 only the strongest.
 */
fun censoredRanges(skips: List<SkipFileRange>, minimumLevel: Int): List<CensorRange> =
    skips.filter { it.handling == SkipHandling.AUDIO && it.level >= minimumLevel }.map { CensorRange(it.startSeconds, it.endSeconds) }
