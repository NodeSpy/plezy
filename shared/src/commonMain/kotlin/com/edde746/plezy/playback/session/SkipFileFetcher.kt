package com.edde746.plezy.playback.session

import com.edde746.plezy.log.Log
import com.edde746.plezy.net.readBody
import com.edde746.plezy.playback.SkipFile
import com.edde746.plezy.playback.SkipFileRange
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.isSuccess
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlin.time.Duration.Companion.seconds

/**
 * Reads a video's VideoSkip file ([SkipFile]) from a skip-file service: a server on the viewer's network that keeps a
 * `.skp` file beside each video and answers `GET <service>/api/skp?path=<the video's path on the media server>` with
 * the file's text, or 404 for a video without one. The request carries no credentials.
 */
class SkipFileFetcher(private val http: HttpClient) {
    /**
     * The skips of the video the media server keeps at [filePath]; empty for a video with a file that has none, null
     * for one without a file and when [service] doesn't answer within [TIMEOUT] or isn't an address, which is logged.
     */
    suspend fun fetch(service: String, filePath: String): List<SkipFileRange>? = try {
        val url = URLBuilder(service.trim()).apply {
            appendPathSegments("api", "skp")
            parameters.append("path", filePath)
        }.build()
        val text = withTimeoutOrNull(TIMEOUT) {
            http.prepareGet(url) { expectSuccess = false }.execute { response ->
                when {
                    response.status == HttpStatusCode.NotFound -> ""
                    else -> {
                        check(response.status.isSuccess()) { "HTTP ${response.status.value}" }
                        val buffer = response.readBody { it.readBuffer(MAX_BYTES + 1) }
                        check(buffer.size <= MAX_BYTES) { "longer than $MAX_BYTES bytes" }
                        buffer.readByteArray().decodeToString().ifEmpty { "\n" }
                    }
                }
            }
        }
        when {
            text == null -> {
                Log.w(TAG) { "skip file: no answer from the service within ${TIMEOUT.inWholeSeconds} s" }
                null
            }
            text.isEmpty() -> null
            else -> SkipFile.parse(text)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, e) { "skip file: the service failed" }
        null
    }

    private companion object {
        const val TAG = "SkipFileFetcher"
        const val MAX_BYTES = 2L * 1024 * 1024
        val TIMEOUT = 5.seconds
    }
}
