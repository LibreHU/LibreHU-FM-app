// SPDX-License-Identifier: AGPL-3.0-or-later
package org.librehu.dab.rtlsdr

/** The HD Radio receiver as [HdTuner] sees it: [HdNative] in the app, a scripted one in tests. See hd_receiver.h. */
internal interface HdReceiver {
    /** The handle; 0: failed, -1: not a stick this driver can use. */
    fun open(fd: Int): Long
    fun close(handle: Long)
    fun description(handle: Long): String
    fun tune(handle: Long, khz: Int): Boolean
    fun pause(handle: Long)
    fun play(handle: Long, program: Int)
    fun await(handle: Long, timeoutMs: Int): Boolean
    fun events(handle: Long, out: ByteArray): Int
    fun audio(handle: Long, out: ByteArray): Int
    fun signal(handle: Long, out: IntArray)
}

/** librtldab.so (src/main/cpp): librtlsdr for the stick, nrsc5 for the decoding. Its messages come with [RtlNative.log]. */
internal object HdNative : HdReceiver {
    external override fun open(fd: Int): Long
    external override fun close(handle: Long)
    external override fun description(handle: Long): String
    external override fun tune(handle: Long, khz: Int): Boolean
    external override fun pause(handle: Long)
    external override fun play(handle: Long, program: Int)
    external override fun await(handle: Long, timeoutMs: Int): Boolean
    external override fun events(handle: Long, out: ByteArray): Int
    external override fun audio(handle: Long, out: ByteArray): Int
    external override fun signal(handle: Long, out: IntArray)
}
