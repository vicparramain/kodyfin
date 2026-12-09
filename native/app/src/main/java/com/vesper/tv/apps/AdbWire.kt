package com.vesper.tv.apps

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The few bytes of adb's own protocol Vesper reads itself, pure (AdbWireTest): a CONNECT message, and whether the
 * answer to it is wireless debugging's offer of TLS (STLS), which tells adbd's connect port apart from anything else
 * listening on the device when mDNS finds nothing ([AdbFinder]'s sweep). And the shell's exit code, which a plain
 * (v1) shell does not carry: each command ends by printing it after a marker ([wrap], [unwrap]).
 *
 * A message is a 24-byte header, little-endian: command, arg0, arg1, the payload's length, its checksum (the sum of
 * its bytes), and the command's complement; then the payload (adb's protocol.txt).
 */
object AdbWire {
    const val CNXN = 0x4e584e43
    const val STLS = 0x534c5453
    const val AUTH = 0x48545541
    /** The version that skips the checksum, and the payload size modern adbd offers. */
    private const val VERSION = 0x01000001
    private const val MAX_PAYLOAD = 1024 * 1024
    const val HEADER = 24
    private val HOST = "host::\u0000".toByteArray(Charsets.US_ASCII)

    /** CONNECT, as any adb client opens with. */
    fun connect(): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER + HOST.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(CNXN).putInt(VERSION).putInt(MAX_PAYLOAD).putInt(HOST.size)
            .putInt(HOST.sumOf { it.toInt() and 0xff }).putInt(CNXN.inv()).put(HOST)
        return buffer.array()
    }

    /** The command of a well-formed header (its magic the command's complement), else null. */
    fun command(header: ByteArray): Int? {
        if (header.size < HEADER) return null
        val buffer = ByteBuffer.wrap(header, 0, HEADER).order(ByteOrder.LITTLE_ENDIAN)
        val command = buffer.getInt(0)
        val magic = buffer.getInt(20)
        return command.takeIf { magic == command.inv() }
    }

    /** Whether [header] is adbd offering TLS: wireless debugging's connect port answers CONNECT so. */
    fun offersTls(header: ByteArray): Boolean = command(header) == STLS

    /** The marker before a command's exit code in what it printed. */
    const val EXIT = "__vesper_exit__"

    /** [command] as one shell line that prints its exit code last, its errors with its output (as dadb's shell v2 gives). */
    fun wrap(command: String): String = "{ $command\n} 2>&1; printf '\\n%s%d\\n' $EXIT \$?"

    /** What a [wrap]ped command printed, and its exit code; null while the marker has not come (the output so far). */
    fun unwrap(text: String): ShellResult? {
        val at = text.lastIndexOf("\n$EXIT")
        if (at < 0) return null
        val tail = text.substring(at + 1 + EXIT.length)
        val end = tail.indexOf('\n')
        if (end < 0) return null
        val exit = tail.substring(0, end).trim().toIntOrNull() ?: return null
        return ShellResult(exit, text.substring(0, at))
    }
}
