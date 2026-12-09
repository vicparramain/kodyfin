package com.vesper.tv.apps

import android.content.Context
import android.provider.Settings
import com.vesper.tv.Out
import dadb.AdbAuthException
import dadb.AdbConnectionClosedException
import dadb.AdbKeyPair
import dadb.AdbTimeoutException
import dadb.Dadb
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException

/** A shell on the TV: Vesper's own adb connection ([SelfAdb], [AdbTls]), or a fake TV in the tests. */
interface AdbShell : Closeable {
    /** Runs [command] to its end; an IOException when the connection fails on the way. */
    @Throws(IOException::class)
    fun run(command: String): ShellResult

    /**
     * adb's tcpip service: adbd answers ("restarting in TCP mode port: 5555") and restarts listening on [port], the
     * connection that asked going with it. Only wireless debugging's connection asks ([AdbRoute.restoreLegacy]).
     */
    @Throws(IOException::class)
    fun tcpip(port: Int): String = throw IOException("tcpip: not on this connection")
}

/** A command's exit code and what it printed (its errors after its output). */
class ShellResult(val exit: Int, val out: String) {
    val ok: Boolean get() = exit == 0
}

/**
 * Vesper's own adb connection to the TV it runs on, for what only the shell may do: Cast's credentials after a
 * reboot without Google TV (docs/launcher.md: Cast, [CastKeeper]). The Streamer's adbd listens on TCP 5555 while
 * USB debugging is on (the computer's way in too); Vesper connects to it at 127.0.0.1 as any adb client does, with
 * a key pair of its own, made once and kept in the app's private storage (noBackupFilesDir, never backed up), never
 * logged nor exported. The first connection makes Android ask on the TV whether to allow debugging from that key;
 * once the household ticks «Permitir siempre» and accepts, every later connection gets in at once, unasked. Android
 * forgets a key nobody used for a week (Settings.Global adb_allowed_connection_time, 7 days by default): the
 * keeper's looks use it every few minutes while Vesper is in front, and after a longer absence the TV asks again.
 *
 * mobile.dev's dadb speaks adb's protocol: Apache-2.0, pure JVM (okio, the Kotlin stdlib), no adb binary, no adb
 * server, maintained (2.0.0, June 2026: typed failures, bounded writes). It sends the public key whenever the TV
 * does not know the key, so any connection may make the TV ask: the background's runs connect only once a connection
 * of the household's got through ([CastKeeper]).
 */
object SelfAdb {
    const val HOST = "127.0.0.1"
    const val PORT = 5555
    /** A key the TV trusts connects in milliseconds: past this, the TV is asking the household. */
    const val ASKING_AFTER_MS = 1_500L
    /** How long a connection the household asked for (Arreglar ahora, the computer's selfadb) waits for their answer. */
    const val ANSWER_MS = 90_000
    /** A background connection's patience for each answer: a key the TV trusts never needs it. */
    const val QUIET_MS = 15_000
    private const val CONNECT_MS = 3_000
    private const val PRIVATE = "adbkey"
    private const val PUBLIC = "adbkey.pub"
    /** adb keeps a key with its comment: Vesper's name in place of dadb's "unknown@unknown". */
    private const val COMMENT = "vesper@tv"

    /** Why a connection did not get through, by either way in ([AdbRoute]), or why a pairing did not ([AdbTls.pair]). */
    enum class Failure {
        /** Nothing listens on 5555: USB debugging is off, or adbd is down. */
        DEBUGGING_OFF,
        /** The TV asked and nobody answered in time (a background connection never waits for one). */
        NO_ANSWER,
        /** The TV said no, or its question was put aside. */
        REFUSED,
        /** adbd closed the connection on the way. */
        CLOSED,
        ERROR,
        /** Wireless debugging's TLS refused Vesper's key: the TV trusts it no longer (or never did). */
        NOT_PAIRED,
        /** No network: wireless debugging has nothing to listen on. */
        NO_NETWORK,
        /** Wireless debugging is off and Vesper may not turn it on (WRITE_SECURE_SETTINGS not granted). */
        NO_PERMISSION,
        /** Vesper turned wireless debugging on and Android turned it off again (a network not trusted always). */
        WIRELESS_OFF,
        /** Wireless debugging is on but its port answered nowhere on the device (or, pairing, the TV's screen closed). */
        NOT_FOUND,
        /** The pairing code was not the one the TV shows. */
        WRONG_CODE,
    }

    /** A connection that did not get through, and why. */
    class NotConnected(val failure: Failure, cause: Throwable? = null) : IOException(failure.name, cause)

    private fun keyDir(context: Context) = File(context.noBackupFilesDir, "adb")

    /**
     * The private half of Vesper's key as dadb keeps it (PKCS#8 in PEM), for wireless debugging's TLS ([AdbTls]): one
     * key, so a key the TV trusts by either way is trusted by both. Made first if it is not there yet.
     */
    @Synchronized
    fun privateKeyPem(context: Context): ByteArray {
        keys(context)
        return File(keyDir(context), PRIVATE).readBytes()
    }

    /** Whether anything listens on the legacy port: a socket's connect alone, no adb handshake, so the TV never asks. */
    fun legacyListening(): Boolean = runCatching {
        java.net.Socket().use { it.connect(java.net.InetSocketAddress(HOST, PORT), CONNECT_MS) }
        true
    }.getOrDefault(false)

    fun hasKey(context: Context): Boolean = File(keyDir(context), PRIVATE).isFile && File(keyDir(context), PUBLIC).isFile

    /**
     * Vesper's key pair (RSA 2048, as adb's own), made the first time and read from the app's private storage after.
     * Made whole or not at all: written beside, flushed to the disk, then renamed into place, so a power cut while it is
     * made leaves no half key. A key that cannot be read any more is made anew (the emulator lost one to a crash of its
     * own, 9 December 2026): the TV then asks for the new one, by its question or a pairing, as for a first key.
     */
    @Synchronized
    fun keys(context: Context): AdbKeyPair {
        val dir = keyDir(context)
        val privateKey = File(dir, PRIVATE)
        val publicKey = File(dir, PUBLIC)
        if (privateKey.isFile && publicKey.isFile) {
            try {
                return AdbKeyPair.read(privateKey, publicKey).also { checkKey(privateKey) }
            } catch (e: Exception) {
                Out.w("adb: Vesper's key could not be read (${e.javaClass.simpleName}), made anew")
            }
        }
        dir.mkdirs()
        val newPrivate = File(dir, "$PRIVATE.new")
        val newPublic = File(dir, "$PUBLIC.new")
        AdbKeyPair.generate(newPrivate, newPublic)
        newPublic.writeText(newPublic.readText().replace("unknown@unknown", COMMENT))
        for (file in listOf(newPrivate, newPublic)) java.io.FileOutputStream(file, true).use { it.fd.sync() }
        // The public half first: a key counts only once both are there (hasKey)
        check(newPublic.renameTo(publicKey) && newPrivate.renameTo(privateKey)) { "key not renamed" }
        Out.i("adb: Vesper's key made")
        return AdbKeyPair.read(privateKey, publicKey)
    }

    /** The private key file's PKCS#8 bytes, parsed as the TLS side parses them: a key half written fails here. */
    private fun checkKey(file: File) {
        java.security.KeyFactory.getInstance("RSA")
            .generatePrivate(java.security.spec.PKCS8EncodedKeySpec(AdbTls.pkcs8(file.readText(Charsets.US_ASCII))))
    }

    /** The key pair gone: Vesper can no longer get in, whatever the TV still trusts (tvspike.py home restore). */
    @Synchronized
    fun forget(context: Context): Boolean = keyDir(context).deleteRecursively()

    /**
     * Whether adbd listens: USB debugging, or wireless debugging alone (the Streamer, 9 December 2026: adb_enabled 0 and
     * adb_wifi_enabled 1, adbd still on port 5555 and answering on the loopback). Unreadable, it is tried anyway.
     */
    fun debuggingOn(context: Context): Boolean = runCatching {
        val resolver = context.contentResolver
        Settings.Global.getInt(resolver, Settings.Global.ADB_ENABLED, 1) == 1 || Settings.Global.getInt(resolver, ADB_WIFI, 0) == 1
    }.getOrDefault(true)

    /** Settings.Global's wireless debugging switch (hidden from the SDK, readable by any app). */
    private const val ADB_WIFI = "adb_wifi_enabled"

    /**
     * Connects to the TV's adbd. The handshake waits up to [waitMs] for each answer: a key the TV does not know is
     * sent, and Android asks the household on the TV meanwhile. Throws [NotConnected] with the reason.
     */
    fun connect(context: Context, waitMs: Int): AdbShell {
        if (!debuggingOn(context)) throw NotConnected(Failure.DEBUGGING_OFF)
        val keys = try {
            keys(context)
        } catch (e: Exception) {
            throw NotConnected(Failure.ERROR, e)
        }
        val dadb = Dadb.create(HOST, PORT, keys, CONNECT_MS, waitMs)
        try {
            // dadb connects on its first use: the handshake, where an unknown key waits for the household's answer
            dadb.supportsFeature("shell_v2")
        } catch (e: Exception) {
            runCatching { dadb.close() }
            throw NotConnected(classify(e), e)
        }
        return DadbShell(dadb)
    }

    /** Why a connection failed, from what dadb threw (its typed failures since 2.0, and the socket's under them). */
    fun classify(error: Throwable): Failure {
        val chain = generateSequence(error) { it.cause }.take(8).toList()
        chain.firstNotNullOfOrNull { it as? NotConnected }?.let { return it.failure }
        return when {
            chain.any { it is AdbAuthException } -> Failure.REFUSED
            // Nothing listening: the socket's own refusal, which dadb wraps as "Failed to connect to <host>:<port>"
            chain.any { it is ConnectException } || error.message.orEmpty().startsWith("Failed to connect") -> Failure.DEBUGGING_OFF
            chain.any { it is SocketTimeoutException || it is AdbTimeoutException } -> Failure.NO_ANSWER
            chain.any { it is AdbConnectionClosedException || it is EOFException || it is SocketException } -> Failure.CLOSED
            else -> Failure.ERROR
        }
    }
}

/** dadb's shell (shell v2: the exit code with the output). */
private class DadbShell(private val dadb: Dadb) : AdbShell {
    override fun run(command: String): ShellResult = try {
        val response = dadb.shell(command)
        ShellResult(response.exitCode, response.allOutput)
    } catch (e: IOException) {
        throw e
    } catch (e: RuntimeException) {
        // A stream dadb could not read (its checks): the same to the ritual as a dropped connection
        throw IOException("shell failed", e)
    }

    override fun close() = dadb.close()
}
