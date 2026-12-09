package com.vesper.tv

import com.vesper.tv.apps.AdbTls
import com.vesper.tv.apps.PairingScreen
import com.vesper.tv.apps.SecureSettings
import com.vesper.tv.apps.SelfAdb.Failure
import io.github.muntashirakon.adb.AdbPairingRequiredException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import javax.net.ssl.SSLException
import javax.net.ssl.SSLProtocolException

/**
 * Vesper's pairing and its TLS identity (docs/launcher.md: Cast): the TV's pairing screen read, the key dadb keeps
 * turned into the certificate adbd reads, failures told apart, and the accessibility services' list kept whole. The
 * codes, ports and addresses are made up.
 */
class PairingTest {

    // ----- the TV's pairing screen ------------------------------------------------------------------------------

    @Test
    fun thePairingScreensCodeAndPortAreReadTogether() {
        val screen = listOf("Vincular con dispositivo", "Código de vinculación Wi-Fi", "482913", "Dirección IP y puerto",
            "192.168.50.7:41879")
        val seen = PairingScreen.read(screen)!!
        assertEquals("482913", seen.code)
        assertEquals(41879, seen.port)
        // A code drawn with a space in the middle, an IPv6 address, Android's own "null" with no IPv4
        assertEquals("482913", PairingScreen.read(listOf("482 913", "[fe80::1%wlan0]:41879"))!!.code)
        assertEquals(41879, PairingScreen.read(listOf("482913", "fe80::1:41879"))!!.port)
        assertEquals(41879, PairingScreen.read(listOf("482913", "null:41879"))!!.port)
    }

    @Test
    fun aCodeAloneOrAnAddressAloneIsNotThePairingScreen() {
        // Wireless debugging's own page: the connect port, no code
        assertNull(PairingScreen.read(listOf("Depuración inalámbrica", "Dirección IP y puerto", "192.168.50.7:37155")))
        // A number of six digits somewhere else in Android's settings
        assertNull(PairingScreen.read(listOf("Espacio", "123456")))
        assertNull(PairingScreen.read(emptyList()))
    }

    @Test
    fun onlyAnAddressAndAPortMakeAPort() {
        assertEquals(5555, PairingScreen.port("10.0.0.2:5555"))
        assertNull(PairingScreen.port("Versión: 12:30"))
        assertNull(PairingScreen.port("192.168.1.7:70000"))
        assertNull(PairingScreen.port("192.168.1.7:"))
        assertNull(PairingScreen.port("192.168.1.7"))
        assertNull(PairingScreen.port("Hora: 21:45"))
    }

    // ----- the key and its certificate -----------------------------------------------------------------------------

    @Test
    fun dadbsKeyBecomesTheCertificateAdbdReads() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        // As dadb writes it: PKCS#8 in PEM, 64 characters a line
        val pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(pair.private.encoded) +
            "\n-----END PRIVATE KEY-----"
        val pkcs8 = AdbTls.pkcs8(pem)
        assertArrayEquals(pair.private.encoded, pkcs8)
        val certificate = AdbTls.certificate(pkcs8, now = 1_765_230_000_000L)
        // The same key: what adbd compares with the keys it trusts
        assertEquals((pair.public as RSAPublicKey).modulus, (certificate.publicKey as RSAPublicKey).modulus)
        certificate.verify(pair.public)
        assertTrue(certificate.subjectX500Principal.name.contains("vesper@tv"))
        certificate.checkValidity(java.util.Date(1_765_230_000_000L + 365L * 86_400_000L))
    }

    // ----- failures told apart -------------------------------------------------------------------------------------

    @Test
    fun aRefusedKeyIsNotPairedWhateverTheTlsProviderSays() {
        assertEquals(Failure.NOT_PAIRED, AdbTls.classify(AdbPairingRequiredException("ADB pairing is required.")))
        assertEquals(Failure.NOT_PAIRED, AdbTls.classify(IOException("x", SSLProtocolException("Read error: protocol error"))))
        assertEquals(Failure.NOT_PAIRED, AdbTls.classify(IOException("Connection failed")))
        assertEquals(Failure.NOT_FOUND, AdbTls.classify(IOException(ConnectException("Connection refused"))))
        assertEquals(Failure.CLOSED, AdbTls.classify(IOException("read", EOFException())))
        assertEquals(Failure.NO_ANSWER, AdbTls.classify(InterruptedException()))
        assertEquals(Failure.ERROR, AdbTls.classify(IllegalStateException("x")))
    }

    @Test
    fun aWrongCodeFailsAfterTlsAClosedScreenBefore() {
        assertEquals(Failure.NOT_FOUND, AdbTls.pairingFailure(ConnectException("Connection refused")))
        assertEquals(Failure.WRONG_CODE, AdbTls.pairingFailure(EOFException()))
        assertEquals(Failure.WRONG_CODE, AdbTls.pairingFailure(IOException("Exchanging message wasn't successful.")))
        assertEquals(Failure.WRONG_CODE, AdbTls.pairingFailure(IOException("Could not exchange peer info.")))
        assertEquals(Failure.CLOSED, AdbTls.pairingFailure(SSLException("handshake")))
        assertEquals(Failure.ERROR, AdbTls.pairingFailure(IllegalArgumentException("x")))
    }

    // ----- the accessibility services' list ------------------------------------------------------------------------

    private val keys = "com.vesper.tv/com.vesper.tv.keys.KeyService"
    private val reader = "com.vesper.tv/com.vesper.tv.apps.PairingReader"
    private val other = "com.example.reader/.Talk"

    @Test
    fun theKeyServiceComesBackAndTheOthersStayAsTheyWere() {
        assertEquals("$other:$keys", SecureSettings.withService(other, keys))
        assertEquals(keys, SecureSettings.withService(null, keys))
        assertEquals(keys, SecureSettings.withService("null", keys))
        // There already, short or long: nothing to write
        assertNull(SecureSettings.withService("com.vesper.tv/.keys.KeyService:$other", keys))
        assertNull(SecureSettings.withService(keys, "com.vesper.tv/.keys.KeyService"))
    }

    @Test
    fun theReaderGoesAndTheKeyServiceStays() {
        assertEquals("com.vesper.tv/.keys.KeyService:$other",
            SecureSettings.withoutService("com.vesper.tv/.keys.KeyService:$reader:$other", reader))
        assertEquals("", SecureSettings.withoutService(reader, reader))
        assertNull(SecureSettings.withoutService(keys, reader))
        assertEquals(keys, SecureSettings.normal("com.vesper.tv/.keys.KeyService"))
        assertEquals(keys, SecureSettings.normal(keys))
    }
}
