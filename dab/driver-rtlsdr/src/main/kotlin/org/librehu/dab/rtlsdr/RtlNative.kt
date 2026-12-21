// SPDX-License-Identifier: AGPL-3.0-or-later
package org.librehu.dab.rtlsdr

/** The receiver as [RtlSdr] sees it: [RtlNative] in the app, a scripted one in tests. See receiver.h. */
internal interface RtlReceiver {
    fun open(fd: Int): Long
    fun close(handle: Long)
    fun description(handle: Long): String
    fun log(): String
    fun tune(handle: Long, khz: Int, timeoutMs: Int): Int
    fun readFic(handle: Long, out: ByteArray): Int
    fun readMsc(handle: Long, out: ByteArray): Int
    fun startAudio(handle: Long, startCu: Int, sizeCu: Int, option: Int, level: Int): Boolean
    fun stopAudio(handle: Long)
    fun antennaPower(handle: Long, on: Boolean)
    fun signal(handle: Long, out: IntArray)
}

/** librtldab.so (src/main/cpp): librtlsdr's register work and our own DAB demodulator. */
internal object RtlNative : RtlReceiver {
    external override fun open(fd: Int): Long
    external override fun close(handle: Long)
    external override fun description(handle: Long): String
    external override fun log(): String
    external override fun tune(handle: Long, khz: Int, timeoutMs: Int): Int
    external override fun readFic(handle: Long, out: ByteArray): Int
    external override fun readMsc(handle: Long, out: ByteArray): Int
    external override fun startAudio(handle: Long, startCu: Int, sizeCu: Int, option: Int, level: Int): Boolean
    external override fun stopAudio(handle: Long)
    external override fun antennaPower(handle: Long, on: Boolean)
    external override fun signal(handle: Long, out: IntArray)
}
