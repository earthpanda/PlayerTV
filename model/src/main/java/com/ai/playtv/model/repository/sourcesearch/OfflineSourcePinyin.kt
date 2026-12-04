package com.ai.playtv.model.repository.sourcesearch

import java.io.InputStream
import java.nio.ByteBuffer
import java.text.Normalizer

/** Immutable single-character readings for playlist names from the bundled Unihan table. */
internal class OfflineSourcePinyin private constructor(
    private val syllables: Array<String>,
    private val readings: IntArray,
) {
    /** Keep Latin runs intact and put a word boundary around each Han syllable. */
    fun transliterate(name: String): String {
        val normalized = Normalizer.normalize(name, Normalizer.Form.NFKD)
        return buildString(normalized.length) {
            var offset = 0
            while (offset < normalized.length) {
                val point = normalized.codePointAt(offset)
                val reading = reading(point)
                if (reading != null) {
                    append(' ').append(reading).append(' ')
                } else if (Character.getType(point) != Character.NON_SPACING_MARK.toInt()) {
                    appendCodePoint(point)
                }
                offset += Character.charCount(point)
            }
        }
    }

    private fun reading(point: Int): String? {
        val position = readings.binarySearch(point shl SYLLABLE_BITS)
        val next = if (position >= 0) position else -position - 1
        val encoded = readings.getOrNull(next) ?: return null
        return if (encoded ushr SYLLABLE_BITS == point) syllables[encoded and SYLLABLE_MASK] else null
    }

    companion object {
        private const val MAGIC = 0x50594E31 // PYN1
        private const val SYLLABLE_BITS = 10
        private const val SYLLABLE_MASK = (1 shl SYLLABLE_BITS) - 1

        /** Read the APK resource once and copy the packed readings in one bulk operation. */
        fun read(input: InputStream): OfflineSourcePinyin {
            val buffer = ByteBuffer.wrap(input.use { it.readBytes() })
            require(buffer.int == MAGIC) { "Invalid offline pinyin table" }
            val syllableCount = buffer.short.toInt()
            require(syllableCount in 1..(1 shl SYLLABLE_BITS))
            val syllables = Array(syllableCount) {
                val size = buffer.short.toInt()
                require(size in 1..buffer.remaining())
                String(buffer.array(), buffer.position(), size, Charsets.US_ASCII).also {
                    buffer.position(buffer.position() + size)
                }
            }
            val readingCount = buffer.int
            require(readingCount > 0 && buffer.remaining().toLong() == readingCount * Int.SIZE_BYTES.toLong())
            val readings = IntArray(readingCount)
            buffer.asIntBuffer().get(readings)
            return OfflineSourcePinyin(syllables, readings)
        }
    }
}
