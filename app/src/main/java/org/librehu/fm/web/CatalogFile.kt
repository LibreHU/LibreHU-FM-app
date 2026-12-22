package org.librehu.fm.web

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/**
 * Compact copy of a country's catalogue on the head unit: read in one go, without a JSON parser (France: about 3 500
 * stations). Written beside, then renamed: a power cut in the middle never leaves half a list.
 */
internal object CatalogFile {
    private const val MAGIC = 0x4C464D43
    private const val VERSION = 1
    private const val MAX_STATIONS = 100_000

    /** A text longer than this is not a name nor an address (and writeUTF takes 65 535 bytes at most). */
    private const val MAX_TEXT = 4_000

    fun encode(
        list: List<CatalogStation>,
        savedAt: Long,
    ): ByteArray {
        val bytes = ByteArrayOutputStream(list.size * 300 + 32)
        val kept = list.filter { it.url.length <= MAX_TEXT }
        DataOutputStream(bytes).use { o ->
            fun text(s: String) = o.writeUTF(s.take(MAX_TEXT))
            o.writeInt(MAGIC)
            o.writeInt(VERSION)
            o.writeLong(savedAt)
            o.writeInt(kept.size)
            kept.forEach { s ->
                text(s.uuid)
                text(s.name)
                text(s.url)
                text(s.favicon)
                text(s.country)
                text(s.state)
                val tags = s.tags.take(Byte.MAX_VALUE.toInt())
                o.writeByte(tags.size)
                tags.forEach(::text)
                text(s.language)
                text(s.codec)
                o.writeInt(s.bitrate)
                o.writeBoolean(s.hls)
                o.writeInt(s.votes)
                o.writeInt(s.clicks)
            }
        }
        return bytes.toByteArray()
    }

    /** Stations and time of the download (ms); null when the copy is damaged, empty or from another version. */
    fun decode(bytes: ByteArray): Pair<List<CatalogStation>, Long>? =
        try {
            DataInputStream(bytes.inputStream()).use { i ->
                if (i.readInt() != MAGIC || i.readInt() != VERSION) return null
                val savedAt = i.readLong()
                val count = i.readInt()
                if (count !in 1..MAX_STATIONS) return null
                // Regions, genres, languages and codecs are the same few words thousands of times: one copy of each.
                val words = HashMap<String, String>()
                fun word(): String = i.readUTF().let { words.getOrPut(it) { it } }
                val list =
                    List(count) {
                        CatalogStation(
                            uuid = i.readUTF(),
                            name = i.readUTF(),
                            url = i.readUTF(),
                            favicon = i.readUTF(),
                            country = word(),
                            state = word(),
                            tags = List(i.readUnsignedByte()) { word() },
                            language = word(),
                            codec = word(),
                            bitrate = i.readInt(),
                            hls = i.readBoolean(),
                            votes = i.readInt(),
                            clicks = i.readInt(),
                        )
                    }
                list to savedAt
            }
        } catch (_: IOException) {
            null
        }

    fun read(file: File): Pair<List<CatalogStation>, Long>? =
        try {
            if (file.exists()) decode(file.readBytes()) else null
        } catch (_: IOException) {
            null
        }

    /** False when the disk refuses it (full): the list still works from the memory. */
    fun write(
        file: File,
        list: List<CatalogStation>,
        savedAt: Long,
    ): Boolean {
        val tmp = File(file.path + ".tmp")
        return try {
            tmp.writeBytes(encode(list, savedAt))
            tmp.renameTo(file)
        } catch (_: IOException) {
            tmp.delete()
            false
        }
    }
}
