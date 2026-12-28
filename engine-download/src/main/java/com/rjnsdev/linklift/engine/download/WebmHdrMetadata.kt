package com.rjnsdev.linklift.engine.download

import java.io.File
import java.io.RandomAccessFile

/**
 * Works around Android's WebM parser rejecting HDR files mastered for 10,000 nits.
 *
 * The parser (libwebm) accepts a mastering display LuminanceMax of at most 9999.99. YouTube HDR
 * streams can declare exactly 10000, and MediaExtractor then fails on the header and reports no
 * tracks at all (RajnishOne/linklift#119).
 */
internal object WebmHdrMetadata {
    private const val MAX_ACCEPTED = 9999.99
    private const val REPLACEMENT = 9999.0

    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_LUMINANCE_MAX = 0x55D9L

    /** Segment > Tracks > TrackEntry > Video > Colour > MasteringMetadata: the path to LuminanceMax. */
    private val PARENTS = setOf(0x18538067L, 0x1654AE6BL, 0xAEL, 0xE0L, 0x55B0L, 0x55D0L)

    /**
     * Lowers an out-of-range LuminanceMax in [file] in place, keeping every element's size.
     * Files that aren't WebM, or that don't need it, are left untouched. Returns whether it changed.
     */
    fun clampMaxLuminance(file: File): Boolean = RandomAccessFile(file, "rw").use { raf ->
        if (raf.length() < 4 || raf.readInt().toLong() and 0xFFFFFFFFL != ID_EBML) return false
        raf.seek(0)
        clampIn(raf, raf.length())
    }

    private fun clampIn(raf: RandomAccessFile, end: Long): Boolean {
        var changed = false
        while (raf.filePointer < end) {
            val id = readVint(raf, end, keepMarker = true) ?: break
            // The track headers come before the media data; don't walk the whole file.
            if (id == ID_CLUSTER) break
            val size = readVint(raf, end, keepMarker = false) ?: break
            val start = raf.filePointer
            // An unknown size (-1) runs to the end of the parent.
            val next = if (size < 0 || size > end - start) end else start + size
            if (id in PARENTS) {
                changed = clampIn(raf, next) || changed
            } else if (id == ID_LUMINANCE_MAX && next - start == size) {
                changed = clampValue(raf, start, size) || changed
            }
            raf.seek(next)
        }
        return changed
    }

    private fun clampValue(raf: RandomAccessFile, start: Long, size: Long): Boolean {
        val value = when (size) {
            4L -> raf.readFloat().toDouble()
            8L -> raf.readDouble()
            else -> return false
        }
        if (!(value > MAX_ACCEPTED)) return false
        raf.seek(start)
        if (size == 4L) raf.writeFloat(REPLACEMENT.toFloat()) else raf.writeDouble(REPLACEMENT)
        return true
    }

    /** EBML variable-length integer; null if it is invalid or cut off, -1 for an unknown size. */
    private fun readVint(raf: RandomAccessFile, end: Long, keepMarker: Boolean): Long? {
        if (raf.filePointer >= end) return null
        val first = raf.readUnsignedByte()
        if (first == 0) return null
        val length = Integer.numberOfLeadingZeros(first) - 23
        if (raf.filePointer + length - 1 > end) return null
        var value = (if (keepMarker) first else first and (0xFF shr length)).toLong()
        repeat(length - 1) { value = (value shl 8) or raf.readUnsignedByte().toLong() }
        val unknown = (1L shl (7 * length)) - 1
        return if (!keepMarker && value == unknown) -1L else value
    }
}
