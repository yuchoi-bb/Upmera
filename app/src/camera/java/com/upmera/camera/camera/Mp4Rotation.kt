package com.upmera.camera.camera

import java.nio.ByteBuffer

/**
 * Changes the rotation of an MP4 video in place by rewriting the video track's
 * display matrix (in `moov/trak/tkhd`). No re-encoding: players and galleries
 * read the rotation from that matrix, just like MediaMuxer's orientation hint.
 */
object Mp4Rotation {

    /** Random access to the file's bytes. */
    interface Io {
        val size: Long
        fun read(position: Long, length: Int): ByteArray
        fun write(position: Long, bytes: ByteArray)
    }

    /**
     * Adds [extraDegrees] (clockwise, multiple of 90) to the video track's rotation.
     * Returns the new rotation, or null if the file could not be understood.
     */
    fun rotate(io: Io, extraDegrees: Int): Int? {
        val offset = findVideoMatrix(io) ?: return null
        val matrix = ByteBuffer.wrap(io.read(offset, 16))
        val current = degreesOf(matrix.getInt(0), matrix.getInt(4)) ?: return null
        val target = ((current + extraDegrees) % 360 + 360) % 360
        io.write(offset, matrixFor(target))
        return target
    }

    /** Rotation of the video track (0/90/180/270), or null. */
    fun rotationOf(io: Io): Int? {
        val offset = findVideoMatrix(io) ?: return null
        val matrix = ByteBuffer.wrap(io.read(offset, 16))
        return degreesOf(matrix.getInt(0), matrix.getInt(4))
    }

    /** File offset of the first 16 bytes (a, b, u, c) of the video track's tkhd matrix. */
    private fun findVideoMatrix(io: Io): Long? {
        var pos = 0L
        while (pos + 8 <= io.size) {
            val (boxSize, headerSize, type) = header(io.read(pos, minOf(16L, io.size - pos).toInt()), io.size - pos)
            if (boxSize < headerSize) return null
            if (type == "moov") {
                if (boxSize > MAX_MOOV) return null
                val moov = io.read(pos, boxSize.toInt())
                return findInMoov(moov)?.let { pos + it }
            }
            pos += boxSize
        }
        return null
    }

    /** Offset within the moov box bytes, or null. */
    private fun findInMoov(moov: ByteArray): Long? {
        for ((trakStart, trakEnd) in children(moov, 8, moov.size, "trak")) {
            var tkhd: Int? = null
            var isVideo = false
            for ((start, end, type) in allChildren(moov, trakStart + 8, trakEnd)) {
                when (type) {
                    "tkhd" -> tkhd = start
                    "mdia" -> isVideo = children(moov, start + 8, end, "hdlr").any { (h, _) ->
                        // full box header (4) + pre_defined (4), then handler type
                        String(moov, h + 8 + 8, 4, Charsets.US_ASCII) == "vide"
                    }
                }
            }
            val t = tkhd ?: continue
            if (!isVideo) continue
            val version = moov[t + 8].toInt()
            return (t + 8 + if (version == 1) 52 else 40).toLong()
        }
        return null
    }

    private fun children(bytes: ByteArray, from: Int, to: Int, type: String) =
        allChildren(bytes, from, to).filter { it.third == type }.map { it.first to it.second }

    /** (start, end, type) of each box between [from] and [to]. */
    private fun allChildren(bytes: ByteArray, from: Int, to: Int): List<Triple<Int, Int, String>> {
        val out = mutableListOf<Triple<Int, Int, String>>()
        var pos = from
        while (pos + 8 <= to) {
            val size = ByteBuffer.wrap(bytes, pos, 4).int.toLong() and 0xFFFFFFFFL
            val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
            val end = if (size == 0L) to else pos + size.toInt()
            if (size in 1..7 || end > to) break
            out += Triple(pos, end, type)
            pos = end
        }
        return out
    }

    private data class Header(val size: Long, val headerSize: Int, val type: String)

    private fun header(bytes: ByteArray, remaining: Long): Header {
        val buf = ByteBuffer.wrap(bytes)
        val size32 = buf.getInt(0).toLong() and 0xFFFFFFFFL
        val type = String(bytes, 4, 4, Charsets.US_ASCII)
        return when (size32) {
            0L -> Header(remaining, 8, type)
            1L -> Header(if (bytes.size >= 16) buf.getLong(8) else 0L, 16, type)
            else -> Header(size32, 8, type)
        }
    }

    private const val ONE = 0x00010000
    private const val MINUS_ONE = -0x00010000
    private const val MAX_MOOV = 64L * 1024 * 1024

    private fun degreesOf(a: Int, b: Int): Int? = when {
        a == ONE && b == 0 -> 0
        a == 0 && b == ONE -> 90
        a == MINUS_ONE && b == 0 -> 180
        a == 0 && b == MINUS_ONE -> 270
        else -> null
    }

    /** First 16 bytes of the matrix (a, b, u, c) plus d, as written by Android's MPEG4Writer. */
    private fun matrixFor(degrees: Int): ByteArray {
        val (a, b, c, d) = when (degrees) {
            90 -> listOf(0, ONE, MINUS_ONE, 0)
            180 -> listOf(MINUS_ONE, 0, 0, MINUS_ONE)
            270 -> listOf(0, MINUS_ONE, ONE, 0)
            else -> listOf(ONE, 0, 0, ONE)
        }
        // Matrix layout: a b u / c d v / x y w — we rewrite a, b, u(=0), c, d.
        return ByteBuffer.allocate(20).putInt(a).putInt(b).putInt(0).putInt(c).putInt(d).array()
    }
}
