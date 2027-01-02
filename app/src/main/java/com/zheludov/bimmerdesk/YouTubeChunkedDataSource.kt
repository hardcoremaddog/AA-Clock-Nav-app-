// SPDX-License-Identifier: GPL-3.0-or-later
package com.zheludov.bimmerdesk

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import kotlin.math.min

/**
 * Splits open-ended or large requests to YouTube's googlevideo.com/videoplayback
 * into 2 MB HTTP byte-range chunks (similar to NewPipe / SmartTube) to prevent
 * HTTP 403 rejections and throttling on long videos while Shorts remain unaffected.
 */
@OptIn(UnstableApi::class)
class YouTubeChunkedDataSource(
    private val upstream: HttpDataSource
) : DataSource {

    class Factory(private val upstreamFactory: HttpDataSource.Factory) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            YouTubeChunkedDataSource(upstreamFactory.createDataSource())
    }

    private var activeChunking = false
    private var originalSpec: DataSpec? = null
    private var curPos = 0L
    private var requestedEnd = -1L
    private var totalLength = -1L
    private var chunkBytesRemaining = 0L
    private var lastChunkRequestedLen = 0L
    private var lastChunkBytesRead = 0L

    private fun isYouTubeVideoPlayback(uri: Uri?): Boolean {
        val host = uri?.host?.lowercase() ?: return false
        val path = uri.path?.lowercase() ?: return false
        return host.contains("googlevideo.com") && path.contains("videoplayback")
    }

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val shouldChunk = isYouTubeVideoPlayback(dataSpec.uri) &&
            (dataSpec.length == C.LENGTH_UNSET.toLong() || dataSpec.length > CHUNK_SIZE)

        if (!shouldChunk) {
            activeChunking = false
            originalSpec = null
            return upstream.open(dataSpec)
        }

        activeChunking = true
        originalSpec = dataSpec
        curPos = dataSpec.position
        requestedEnd = if (dataSpec.length == C.LENGTH_UNSET.toLong()) -1L else dataSpec.position + dataSpec.length
        totalLength = -1L
        chunkBytesRemaining = 0L
        lastChunkRequestedLen = 0L
        lastChunkBytesRead = 0L

        openNextChunk()
        return when {
            requestedEnd > 0L -> (requestedEnd - dataSpec.position).coerceAtLeast(0L)
            totalLength > 0L -> (totalLength - dataSpec.position).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
    }

    private fun openNextChunk(): Boolean {
        val base = originalSpec ?: return false
        val limitEnd = when {
            requestedEnd > 0L && totalLength > 0L -> min(requestedEnd, totalLength)
            requestedEnd > 0L -> requestedEnd
            totalLength > 0L -> totalLength
            else -> -1L
        }
        if (limitEnd > 0L && curPos >= limitEnd) return false

        val chunkLen = if (limitEnd > 0L) {
            min(CHUNK_SIZE, limitEnd - curPos)
        } else {
            CHUNK_SIZE
        }
        if (chunkLen <= 0L) return false

        val chunkSpec = base.buildUpon()
            .setPosition(curPos)
            .setLength(chunkLen)
            .build()

        val opened = upstream.open(chunkSpec)
        lastChunkRequestedLen = chunkLen
        lastChunkBytesRead = 0L
        chunkBytesRemaining = if (opened != C.LENGTH_UNSET.toLong()) opened else chunkLen

        // Parse Content-Range: bytes start-end/total
        val headers = upstream.responseHeaders
        val cr = headers.entries.firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value?.firstOrNull()
        if (!cr.isNullOrBlank()) {
            val totalStr = cr.substringAfter('/', "").trim()
            val parsed = totalStr.toLongOrNull()
            if (parsed != null && parsed > 0L) {
                totalLength = parsed
            }
        } else if (totalLength < 0L && opened != C.LENGTH_UNSET.toLong() && opened < chunkLen) {
            totalLength = curPos + opened
        }
        return true
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!activeChunking) return upstream.read(buffer, offset, length)
        if (length == 0) return 0

        if (chunkBytesRemaining <= 0L) {
            try { upstream.close() } catch (_: Exception) {}
            if (!openNextChunk()) return C.RESULT_END_OF_INPUT
        }

        val toRead = min(length.toLong(), chunkBytesRemaining).toInt()
        val n = upstream.read(buffer, offset, toRead)
        if (n == C.RESULT_END_OF_INPUT) {
            val moreExpected = (totalLength > 0L && curPos < totalLength) ||
                (requestedEnd > 0L && curPos < requestedEnd) ||
                (lastChunkBytesRead >= lastChunkRequestedLen && lastChunkRequestedLen > 0L)
            if (!moreExpected) return C.RESULT_END_OF_INPUT
            try { upstream.close() } catch (_: Exception) {}
            if (!openNextChunk()) return C.RESULT_END_OF_INPUT
            val retryRead = min(length.toLong(), chunkBytesRemaining).toInt()
            val n2 = upstream.read(buffer, offset, retryRead)
            if (n2 <= 0) return n2
            curPos += n2
            chunkBytesRemaining -= n2
            lastChunkBytesRead += n2
            return n2
        }

        if (n > 0) {
            curPos += n
            chunkBytesRemaining -= n
            lastChunkBytesRead += n
        }
        return n
    }

    override fun getUri(): Uri? = if (activeChunking) originalSpec?.uri ?: upstream.uri else upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        activeChunking = false
        originalSpec = null
        chunkBytesRemaining = 0L
        upstream.close()
    }

    companion object {
        private const val CHUNK_SIZE = 2L * 1024L * 1024L
    }
}
