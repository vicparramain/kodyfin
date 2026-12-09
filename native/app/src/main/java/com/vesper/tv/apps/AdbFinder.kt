package com.vesper.tv.apps

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.SystemClock
import java.io.DataInputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Where wireless debugging listens on this device (docs/launcher.md: Cast). adbd picks its ports at random and
 * announces them by mDNS: `_adb-tls-connect._tcp` while wireless debugging is on, `_adb-tls-pairing._tcp` while the
 * pairing screen shows a code. NsdManager finds them on the device itself (App Manager and Shizuku do the same), and only
 * a service at one of the device's own addresses counts: another phone or TV on the network announces its own.
 *
 * Should mDNS find nothing (a network that drops multicast, a stack that skips its own host), the connect port is
 * looked for by hand: every port of the loopback's ephemeral range, those that take a connection then asked adb's
 * CONNECT, and the one that answers with adbd's offer of TLS is it ([AdbWire]). A sweep never touches the pairing port
 * (only the connect port is swept for), and it runs only when mDNS gave nothing.
 */
object AdbFinder {
    const val CONNECT = "_adb-tls-connect._tcp"
    const val PAIRING = "_adb-tls-pairing._tcp"
    private const val RESOLVE_MS = 5_000L
    /** Linux's ephemeral ports, where adbd's own bind to port 0 lands (net.ipv4.ip_local_port_range). */
    private const val SWEEP_FROM = 32768
    private const val SWEEP_TO = 60999
    private const val SWEEP_THREADS = 16
    private const val SWEEP_CONNECT_MS = 150
    private const val PROBE_MS = 1_500

    /** A service of this device: its port, and the address mDNS gave (the loopback is tried first anyway). */
    class Found(val port: Int, val host: String?)

    /** Wireless debugging's connect port: mDNS within [waitMs], else the loopback swept. Null when neither found it. */
    fun connectPort(context: Context, waitMs: Long): Found? =
        mdns(context, CONNECT, waitMs) ?: sweep()?.let { Found(it, null) }

    /** The hosts to try for [found], the loopback first. */
    fun hosts(found: Found?): List<String> = listOfNotNull(SelfAdb.HOST, found?.host)

    /**
     * A service of [type] at one of this device's addresses, by mDNS within [waitMs]: each one found resolved in
     * turn (NsdManager resolves one at a time), the first of this device's taken.
     */
    @Suppress("DEPRECATION")
    fun mdns(context: Context, type: String, waitMs: Long): Found? {
        val nsd = context.getSystemService(NsdManager::class.java) ?: return null
        val own = ownAddresses()
        val found = LinkedBlockingQueue<NsdServiceInfo>()
        val failed = CountDownLatch(1)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = failed.countDown()
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                found.offer(info)
            }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
        }
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: RuntimeException) {
            return null
        }
        try {
            val deadline = SystemClock.elapsedRealtime() + waitMs
            while (failed.count > 0) {
                val left = deadline - SystemClock.elapsedRealtime()
                if (left <= 0) return null
                val info = found.poll(minOf(left, 500L), TimeUnit.MILLISECONDS) ?: continue
                val resolved = resolve(nsd, info, minOf(RESOLVE_MS, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L)))
                    ?: continue
                val host = resolved.host ?: continue
                if (resolved.port in 1..65535 && (host.isLoopbackAddress || plain(host) in own)) {
                    return Found(resolved.port, plain(host))
                }
            }
            return null
        } finally {
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolve(nsd: NsdManager, info: NsdServiceInfo, waitMs: Long): NsdServiceInfo? {
        val result = AtomicReference<NsdServiceInfo?>()
        val done = CountDownLatch(1)
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = done.countDown()
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    result.set(serviceInfo)
                    done.countDown()
                }
            })
        } catch (e: RuntimeException) {
            return null
        }
        done.await(waitMs, TimeUnit.MILLISECONDS)
        return result.get()
    }

    /** This device's addresses, IPv6 ones without their scope. */
    private fun ownAddresses(): Set<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }.map { plain(it) }.toSet()
    }.getOrDefault(emptySet())

    private fun plain(address: InetAddress): String =
        address.hostAddress.orEmpty().let { if (address is Inet6Address) it.substringBefore('%') else it }

    /**
     * The loopback's ephemeral ports, [SWEEP_THREADS] at a time: a closed one refuses at once, an open one is asked
     * adb's CONNECT and is adbd's connect port when it answers with STLS. Some seconds of work, once, when mDNS failed.
     */
    fun sweep(): Int? {
        val next = AtomicInteger(SWEEP_FROM)
        val open = LinkedBlockingQueue<Int>()
        val pool = Executors.newFixedThreadPool(SWEEP_THREADS) { task -> Thread(task, "vesper-adb-sweep").apply { isDaemon = true } }
        try {
            repeat(SWEEP_THREADS) {
                pool.execute {
                    while (true) {
                        val port = next.getAndIncrement()
                        if (port > SWEEP_TO) break
                        val listening = runCatching {
                            Socket().use { it.connect(InetSocketAddress(SelfAdb.HOST, port), SWEEP_CONNECT_MS) }
                            true
                        }.getOrDefault(false)
                        if (listening) open.offer(port)
                    }
                }
            }
            pool.shutdown()
            pool.awaitTermination(60, TimeUnit.SECONDS)
        } finally {
            pool.shutdownNow()
        }
        return open.toList().sorted().firstOrNull { offersTls(it) }
    }

    /** Whether the loopback's [port] is still wireless debugging's connect port (adbd picks a new one as it restarts). */
    fun isConnectPort(port: Int): Boolean = offersTls(port)

    /** Whether the loopback's [port] answers adb's CONNECT with STLS: wireless debugging's connect port. */
    private fun offersTls(port: Int): Boolean = runCatching {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(SelfAdb.HOST, port), PROBE_MS)
            socket.soTimeout = PROBE_MS
            socket.getOutputStream().apply { write(AdbWire.connect()); flush() }
            val header = ByteArray(AdbWire.HEADER)
            DataInputStream(socket.getInputStream()).readFully(header)
            AdbWire.offersTls(header)
        }
    }.getOrDefault(false)
}
