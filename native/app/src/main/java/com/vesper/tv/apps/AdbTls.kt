package com.vesper.tv.apps

import android.content.Context
import android.os.Build
import com.vesper.tv.apps.SelfAdb.Failure
import com.vesper.tv.apps.SelfAdb.NotConnected
import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbConnection
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.PairingConnectionCtx
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.math.BigInteger
import java.net.ConnectException
import java.net.SocketException
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Vesper's adb connection by wireless debugging (docs/launcher.md: Cast), for the boot after which the legacy port is
 * gone: TLS to the port adbd announces ([AdbFinder]), and the pairing that makes the TV trust a key without the
 * legacy port's question. Both with Vesper's one key ([SelfAdb.privateKeyPem]), wrapped in a self-signed certificate:
 * adbd compares the key a certificate carries with the keys it trusts, whichever way each was trusted, and looks at
 * nothing else in it. The key never leaves the app's private storage; nothing here logs it, an address or a code.
 *
 * libadb-android 3.1.1 speaks the protocol (App Manager's library, GPL-3.0-or-later OR Apache-2.0): adb's messages
 * and the TLS upgrade (STLS), and the pairing, SPAKE2 over TLS 1.3 with the RFC 5705 exporter, then the key sent
 * encrypted (spake2-android, BoringSSL's SPAKE2 in a small native library; BouncyCastle's HKDF and AES-GCM). Google's
 * Conscrypt is the TLS provider of those two connections alone, found by libadb-android and never installed as the
 * app's: the platform's own needs a hidden class for the exporter.
 */
object AdbTls {
    /** The name the TV lists Vesper's key under (Depuración inalámbrica › Dispositivos vinculados), as SelfAdb's comment. */
    const val NAME = "vesper@tv"
    /** The handshake and adb's CONNECT on the loopback take well under a second: past this, nobody is answering. */
    const val CONNECT_MS = 10_000L
    /** A command's longest: the ritual's are short; one that hangs has its connection closed. */
    const val COMMAND_MS = 90_000L
    const val TCPIP_MS = 10_000L
    /** The pairing's exchange, four messages on the loopback. */
    const val PAIR_MS = 30_000L
    private const val CERT_YEARS = 20L
    private const val DAY_MS = 86_400_000L

    /** One thread closes what hangs past its time (libadb-android's reads wait for ever). */
    private val watchdog: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "vesper-adb-watchdog").apply { isDaemon = true }
    }

    /** Vesper's key as the TLS connections present it: the key's bytes, and the certificate made around it once. */
    private class Identity(val pkcs8: ByteArray, val certificate: X509Certificate) {
        /** A new key object for each connection: libadb-android destroys the one it was given as it closes. */
        fun key(): PrivateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
    }

    @Volatile
    private var identity: Identity? = null

    /** The key from SelfAdb's file and a certificate around its public half: made once a process, again after a forget. */
    @Synchronized
    private fun identity(context: Context): Identity {
        val pkcs8 = pkcs8(String(SelfAdb.privateKeyPem(context), Charsets.US_ASCII))
        val known = identity
        if (known != null && known.pkcs8.contentEquals(pkcs8)) return known
        // Another key than libadb-android's context was made with (made anew): that context goes too
        if (known != null) forgetContext()
        return Identity(pkcs8, certificate(pkcs8, System.currentTimeMillis())).also { identity = it }
    }

    /**
     * A self-signed certificate around the public half of the RSA key [pkcs8], signed with it (SHA-256): what adbd reads
     * the key from. Its name and dates are adb's business alone, which reads only the key.
     */
    fun certificate(pkcs8: ByteArray, now: Long): X509Certificate {
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8)) as RSAPrivateCrtKey
        val public = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(key.modulus, key.publicExponent))
        val name = X500Name("CN=$NAME")
        return JcaX509CertificateConverter().getCertificate(
            JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now), Date(now - DAY_MS), Date(now + CERT_YEARS * 365 * DAY_MS),
                name, public).build(JcaContentSignerBuilder("SHA256withRSA").build(key)))
    }

    /** The bytes of a PEM PKCS#8 private key (dadb writes "-----BEGIN PRIVATE KEY-----", 64 characters a line). */
    fun pkcs8(pem: String): ByteArray {
        val body = pem.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("-----") }.joinToString("")
        return Base64.getDecoder().decode(body)
    }

    /**
     * Forgotten with the key (SelfAdb.forget). libadb-android keeps the TLS context it made with the first key for the
     * process's life (its SslUtils.sslContext): emptied too, so a new key is the one presented next.
     */
    @Synchronized
    fun forget() {
        identity = null
        forgetContext()
    }

    private fun forgetContext() {
        runCatching {
            Class.forName("io.github.muntashirakon.adb.SslUtils").getDeclaredField("sslContext")
                .apply { isAccessible = true }.set(null, null)
        }
    }

    /**
     * TLS to wireless debugging's [port], trying [hosts] in turn (the loopback first; the device's own address as mDNS
     * gave it, should adbd listen there alone). [NotConnected]: [Failure.NOT_PAIRED] when adbd refused the key,
     * [Failure.NOT_FOUND] when nothing listens there any more, [Failure.NO_ANSWER] when the handshake never ends.
     */
    fun connect(context: Context, port: Int, hosts: List<String>): AdbShell {
        val identity = try {
            identity(context)
        } catch (e: Exception) {
            throw NotConnected(Failure.ERROR, e)
        }
        var failure = NotConnected(Failure.NOT_FOUND)
        for (host in hosts.distinct()) {
            val connection = try {
                AdbConnection.create(host, port, identity.key(), identity.certificate, Build.VERSION.SDK_INT)
            } catch (e: IOException) {
                // Nothing listens there (the port of an adbd since restarted): the next host, or not found
                failure = NotConnected(Failure.NOT_FOUND, e)
                continue
            }
            val connected = try {
                connection.connect(CONNECT_MS, TimeUnit.MILLISECONDS, true)
            } catch (e: Exception) {
                runCatching { connection.close() }
                throw NotConnected(classify(e), e)
            }
            if (!connected) {
                runCatching { connection.close() }
                throw NotConnected(Failure.NO_ANSWER)
            }
            return TlsShell(connection)
        }
        throw failure
    }

    /**
     * Why a TLS connection failed. adbd refuses a key it does not trust in the TLS handshake itself: libadb-android
     * says so (AdbPairingRequiredException) when the TLS provider's error is a protocol error, and gives up with a bare
     * "Connection failed" otherwise, which on a port known to be adbd's is the same refusal.
     */
    fun classify(error: Throwable): Failure {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        return when {
            chain.any { it is AdbPairingRequiredException || it is AdbAuthenticationFailedException } -> Failure.NOT_PAIRED
            chain.any { it is SSLException } -> Failure.NOT_PAIRED
            chain.any { it is ConnectException } -> Failure.NOT_FOUND
            error is IOException && error.message == "Connection failed" -> Failure.NOT_PAIRED
            chain.any { it is EOFException || it is SocketException } -> Failure.CLOSED
            error is InterruptedException -> Failure.NO_ANSWER
            else -> Failure.ERROR
        }
    }

    /**
     * Pairs Vesper's key with the TV: the 6-digit [code] wireless debugging's pairing screen shows, at the [port] it
     * announces (or shows beside the code). [NotConnected]: [Failure.NOT_FOUND] when nothing listens there (the screen
     * closed, so its pairing too), [Failure.WRONG_CODE] when the TV turned the code down, [Failure.ERROR] otherwise.
     */
    fun pair(context: Context, port: Int, code: String, hosts: List<String>) {
        if (code.length != 6 || !code.all { it in '0'..'9' }) throw NotConnected(Failure.WRONG_CODE)
        val identity = try {
            identity(context)
        } catch (e: Exception) {
            throw NotConnected(Failure.ERROR, e)
        }
        var failure = NotConnected(Failure.NOT_FOUND)
        for (host in hosts.distinct()) {
            val pairing = try {
                PairingConnectionCtx(host, port, code.toByteArray(Charsets.US_ASCII), identity.key(), identity.certificate, NAME)
            } catch (e: Throwable) {
                // A missing native library (SPAKE2's, Conscrypt's) is an Error: told as a failure, never the app's end
                throw NotConnected(Failure.ERROR, e)
            }
            val timer = watchdog.schedule({ runCatching { pairing.close() } }, PAIR_MS, TimeUnit.MILLISECONDS)
            try {
                pairing.start()
                return
            } catch (e: ConnectException) {
                failure = NotConnected(Failure.NOT_FOUND, e)
            } catch (e: Throwable) {
                throw NotConnected(pairingFailure(e), e)
            } finally {
                timer.cancel(false)
                runCatching { pairing.close() }
            }
        }
        throw failure
    }

    /**
     * Why a pairing failed once the TV's pairing port answered. A wrong code fails after TLS: the two sides' SPAKE2
     * keys differ, the TV cannot read Vesper's encrypted key and closes, and Vesper's read of the TV's answer ends.
     */
    fun pairingFailure(error: Throwable): Failure {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        return when {
            chain.any { it is ConnectException } -> Failure.NOT_FOUND
            chain.any { it is EOFException } -> Failure.WRONG_CODE
            chain.any { it.message.orEmpty().lowercase().let { m -> "exchang" in m || "peer info" in m } } -> Failure.WRONG_CODE
            chain.any { it is SSLException || it is SocketException } -> Failure.CLOSED
            else -> Failure.ERROR
        }
    }

    /** libadb-android's connection as Vesper's shell: one stream a command, read up to its exit code. */
    private class TlsShell(private val connection: AdbConnection) : AdbShell {
        override fun run(command: String): ShellResult {
            val text = service("shell:" + AdbWire.wrap(command), COMMAND_MS) { AdbWire.unwrap(it) != null }
            return AdbWire.unwrap(text) ?: throw IOException("the shell ended without its exit code")
        }

        override fun tcpip(port: Int): String = service("tcpip:$port", TCPIP_MS) { '\n' in it }

        /**
         * [destination]'s answer, read until [done] says it is whole: never up to the stream's end, which
         * libadb-android's reads can miss when adbd closes the stream before its last bytes were read. Past [timeoutMs]
         * the connection is closed, and the read ends with an IOException.
         */
        private fun service(destination: String, timeoutMs: Long, done: (String) -> Boolean): String {
            val timer = watchdog.schedule({ runCatching { connection.close() } }, timeoutMs, TimeUnit.MILLISECONDS)
            try {
                val stream = connection.open(destination)
                try {
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val text = bytes.toString(Charsets.UTF_8.name())
                        if (done(text) || stream.isClosed) return text
                        val read = stream.read(buffer, 0, buffer.size)
                        if (read < 0) return bytes.toString(Charsets.UTF_8.name())
                        bytes.write(buffer, 0, read)
                    }
                } finally {
                    runCatching { stream.close() }
                }
            } catch (e: IOException) {
                throw e
            } catch (e: Exception) {
                // Interrupted, or the connection gone between two commands (libadb-android's own checks)
                throw IOException("adb stream failed", e)
            } finally {
                timer.cancel(false)
            }
        }

        override fun close() {
            runCatching { connection.close() }
        }
    }
}
