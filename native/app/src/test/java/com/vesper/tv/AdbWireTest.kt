package com.vesper.tv

import com.vesper.tv.apps.AdbWire
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The bytes of adb's protocol Vesper reads itself (docs/launcher.md: Cast): CONNECT, STLS, and the shell's exit code. */
class AdbWireTest {

    private fun header(command: Int, magic: Int = command.inv()): ByteArray = ByteBuffer.allocate(AdbWire.HEADER)
        .order(ByteOrder.LITTLE_ENDIAN).putInt(command).putInt(0x01000000).putInt(0).putInt(0).putInt(0).putInt(magic).array()

    @Test
    fun connectIsAdbsOwnHelloWithItsChecksumAndMagic() {
        val bytes = AdbWire.connect()
        val payload = "host::\u0000".toByteArray()
        assertEquals(AdbWire.HEADER + payload.size, bytes.size)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(AdbWire.CNXN, buffer.getInt(0))
        assertEquals(0x01000001, buffer.getInt(4))
        assertEquals(payload.size, buffer.getInt(12))
        assertEquals(payload.sumOf { it.toInt() and 0xff }, buffer.getInt(16))
        assertEquals(AdbWire.CNXN.inv(), buffer.getInt(20))
        assertArrayEquals(payload, bytes.copyOfRange(AdbWire.HEADER, bytes.size))
        assertEquals(AdbWire.CNXN, AdbWire.command(bytes))
    }

    @Test
    fun onlyAWellFormedStlsIsWirelessDebuggingsOffer() {
        assertTrue(AdbWire.offersTls(header(AdbWire.STLS)))
        assertFalse(AdbWire.offersTls(header(AdbWire.AUTH)))
        assertFalse(AdbWire.offersTls(header(AdbWire.CNXN)))
        // A magic that is not the command's complement: some other service's bytes
        assertFalse(AdbWire.offersTls(header(AdbWire.STLS, magic = 0)))
        assertNull(AdbWire.command(ByteArray(10)))
        assertFalse(AdbWire.offersTls("HTTP/1.1 400 Bad Request\r\n\r\n".toByteArray()))
    }

    @Test
    fun aWrappedCommandPrintsItsExitCodeLast() {
        val wrapped = AdbWire.wrap("dumpsys dropbox | grep -c -E 'system_app_crash|system_server_crash'")
        assertTrue(wrapped.startsWith("{ dumpsys dropbox | grep -c -E 'system_app_crash|system_server_crash'\n} 2>&1; "))
        assertTrue(wrapped.endsWith("printf '\\n%s%d\\n' __vesper_exit__ \$?"))
    }

    @Test
    fun theExitCodeComesBackWithTheOutputAsItWas() {
        val done = AdbWire.unwrap("package:com.google.android.apps.tv.launcherx\n\n__vesper_exit__0\n")!!
        assertEquals(0, done.exit)
        assertEquals("package:com.google.android.apps.tv.launcherx\n", done.out)
        assertTrue(done.ok)
        // No output at all, an error code, output without its own last newline
        assertEquals("", AdbWire.unwrap("\n__vesper_exit__1\n")!!.out)
        assertEquals(1, AdbWire.unwrap("\n__vesper_exit__1\n")!!.exit)
        assertEquals("2", AdbWire.unwrap("2\n__vesper_exit__0\n")!!.out)
        // Not whole yet: the marker not come, or its line not ended
        assertNull(AdbWire.unwrap("package:a\n"))
        assertNull(AdbWire.unwrap("package:a\n\n__vesper_exit__0"))
        // The last marker wins: a command that printed the word itself
        assertEquals("x\n__vesper_exit__7\n", AdbWire.unwrap("x\n__vesper_exit__7\n\n__vesper_exit__0\n")!!.out)
    }
}
