package com.upmera.camera.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class Mp4RotationTest {

    private class MemoryIo(var bytes: ByteArray) : Mp4Rotation.Io {
        override val size get() = bytes.size.toLong()
        override fun read(position: Long, length: Int) = bytes.copyOfRange(position.toInt(), position.toInt() + length)
        override fun write(position: Long, bytes: ByteArray) {
            bytes.copyInto(this.bytes, position.toInt())
        }
    }

    private fun box(type: String, vararg payload: ByteArray): ByteArray {
        val body = ByteArrayOutputStream().apply { payload.forEach { write(it) } }.toByteArray()
        return ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray()).put(body).array()
    }

    /** tkhd version 0 with the given matrix a, b, c, d. */
    private fun tkhd(a: Int, b: Int, c: Int, d: Int): ByteArray {
        val buf = ByteBuffer.allocate(84)
        buf.putInt(0x00000007) // version 0, flags
        buf.position(4 + 36) // times, ids, reserved, layer, volume...
        buf.putInt(a).putInt(b).putInt(0).putInt(c).putInt(d).putInt(0).putInt(0).putInt(0).putInt(0x40000000)
        buf.putInt(1920 shl 16).putInt(1080 shl 16)
        return box("tkhd", buf.array())
    }

    private fun hdlr(handler: String) =
        box("hdlr", ByteArray(8), handler.toByteArray(), ByteArray(12), byteArrayOf(0))

    private fun trak(tkhd: ByteArray, handler: String) = box("trak", tkhd, box("mdia", box("mdhd", ByteArray(24)), hdlr(handler)))

    private val identity = intArrayOf(0x10000, 0, 0, 0x10000)
    private val rot90 = intArrayOf(0, 0x10000, -0x10000, 0)

    private fun file(videoMatrix: IntArray) = ByteArrayOutputStream().apply {
        write(box("ftyp", "isom".toByteArray(), ByteArray(4)))
        write(box("mdat", ByteArray(100) { 7 }))
        write(
            box(
                "moov",
                box("mvhd", ByteArray(100)),
                trak(tkhd(identity[0], identity[1], identity[2], identity[3]), "soun"),
                trak(tkhd(videoMatrix[0], videoMatrix[1], videoMatrix[2], videoMatrix[3]), "vide"),
            ),
        )
    }.toByteArray()

    @Test
    fun portraitVideoTurnedToLandscape() {
        val io = MemoryIo(file(rot90)) // CameraX recorded "portrait" (90°)
        assertEquals(90, Mp4Rotation.rotationOf(io))
        assertEquals(0, Mp4Rotation.rotate(io, 270))
        assertEquals(0, Mp4Rotation.rotationOf(io))
    }

    @Test
    fun rotationsCompose() {
        val io = MemoryIo(file(identity))
        assertEquals(90, Mp4Rotation.rotate(io, 90))
        assertEquals(270, Mp4Rotation.rotate(io, 180))
        assertEquals(270, Mp4Rotation.rotationOf(io))
    }

    @Test
    fun onlyVideoTrackChangesAndFileSizeIsKept() {
        val original = file(rot90)
        val io = MemoryIo(original.copyOf())
        Mp4Rotation.rotate(io, 90)
        assertEquals(original.size, io.bytes.size)
        // The audio track (first trak) still has the identity matrix.
        val audioTkhd = String(io.bytes).indexOf("tkhd")
        val matrix = ByteBuffer.wrap(io.bytes, audioTkhd + 4 + 40, 16)
        assertArrayEquals(intArrayOf(0x10000, 0, 0, 0), IntArray(4) { matrix.int })
    }

    @Test
    fun notAnMp4() {
        assertNull(Mp4Rotation.rotate(MemoryIo(ByteArray(64) { 1 }), 90))
    }
}
