// SPDX-License-Identifier: AGPL-3.0-or-later
package org.librehu.dab.rtlsdr

/** The PMR446 receiver as [RtlPmr] sees it: [PmrNative] in the app, a scripted one in tests. See pmr_receiver.h. */
internal interface PmrReceiver {
    /** The handle; 0: failed, -1: not a stick this driver can use. */
    fun open(fd: Int): Long
    fun close(handle: Long)
    fun description(handle: Long): String
    fun play(handle: Long, channel: Int, tenths: Int): Boolean
    fun pause(handle: Long)
    fun await(handle: Long, timeoutMs: Int): Boolean
    fun audio(handle: Long, out: ByteArray): Int
    fun signal(handle: Long, out: IntArray)
}

/** librtldab.so (src/main/cpp): librtlsdr for the stick, pmr_dsp.cpp for the rest. Its messages come with [RtlNative.log]. */
internal object PmrNative : PmrReceiver {
    external override fun open(fd: Int): Long
    external override fun close(handle: Long)
    external override fun description(handle: Long): String
    external override fun play(handle: Long, channel: Int, tenths: Int): Boolean
    external override fun pause(handle: Long)
    external override fun await(handle: Long, timeoutMs: Int): Boolean
    external override fun audio(handle: Long, out: ByteArray): Int
    external override fun signal(handle: Long, out: IntArray)
}
