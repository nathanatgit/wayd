package com.nathanhanapps.wayd.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.nathanhanapps.wayd.core.db.DnsDao
import com.nathanhanapps.wayd.core.db.DnsRecord
import com.nathanhanapps.wayd.core.db.Flow
import com.nathanhanapps.wayd.core.db.FlowDao
import com.nathanhanapps.wayd.core.db.Message
import com.nathanhanapps.wayd.core.db.MessageDao
import com.nathanhanapps.wayd.core.db.Session
import com.nathanhanapps.wayd.core.db.SessionDao
import com.nathanhanapps.wayd.core.model.Privilege
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The recording VPN. Routes all traffic into the Rust netstack, which relays it to the real network.
 * The app excludes itself from the VPN so the relay's own sockets bypass the tunnel (no `protect()` needed).
 */
@AndroidEntryPoint
class WaydVpnService : VpnService() {
    @Inject lateinit var state: CaptureState
    @Inject lateinit var sessions: SessionDao
    @Inject lateinit var flows: FlowDao
    @Inject lateinit var dns: DnsDao
    @Inject lateinit var messageDao: MessageDao
    @Inject lateinit var interceptHook: InterceptHook
    @Inject lateinit var blocking: BlockingRules
    @Inject lateinit var recording: TrafficRecording
    @Inject lateinit var routing: RoutingBridge

    private val policyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val packageChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Stop rather than transferring an active routing grant to a changed
            // installation/UID. Fresh startup revalidates every selected signer.
            if (routing.affected(intent.data?.schemeSpecificPart)) onControl { stopCapture(null) }
            policyScope.launch { runCatching { blocking.refresh() } }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        androidx.core.content.ContextCompat.registerReceiver(this, packageChanges, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /**
     * Start and stop run here, one at a time and in arrival order, never on the main thread: starting compiles the Clash
     * profile and writes the database, stopping joins the polling thread. On the main thread either one can exceed the
     * ANR limit, most easily while AI analysis keeps the CPU or database busy. The fields below belong to this thread
     * (the polling thread reads only [running]).
     */
    private val control = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "wayd-vpn-control") }

    /** Queues [block] on the control thread; ignored once the service is being destroyed. */
    private fun onControl(block: () -> Unit) {
        runCatching { control.execute(block) }
    }

    private var pfd: ParcelFileDescriptor? = null
    private var native: NativeNet? = null
    private var handle = 0L
    private var worker: Thread? = null
    @Volatile private var running = false
    private var sessionId = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> onControl { stopCapture(startId) }
            else -> {
                // The foreground promise of startForegroundService must be kept on this thread, within seconds.
                if (!running) state.reset(CapturePhase.STARTING)
                promote(0, 0)
                onControl { startCapture(intent, startId) }
            }
        }
        return START_NOT_STICKY
    }

    override fun onRevoke() {
        onControl { stopCapture(null) } // the user turned the VPN off in system settings
    }

    override fun onDestroy() {
        onControl { stopCapture(null) }
        control.shutdown()
        unregisterReceiver(packageChanges)
        policyScope.cancel()
        super.onDestroy()
    }

    /**
     * Stops the service for the command [startId] only if no newer command arrived since (null: unconditionally), so a
     * stop that is still queued behind a fresh start does not end that start.
     */
    private fun finish(startId: Int?) {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        if (startId == null) stopSelf() else stopSelfResult(startId)
    }

    private fun startCapture(intent: Intent?, startId: Int) {
        if (running) return
        state.reset(CapturePhase.STARTING)

        val tun = Builder()
            .setSession("WAYD")
            .setMtu(MTU)
            .addAddress("10.111.222.1", 24)
            .addRoute("0.0.0.0", 0)
            .apply {
                // Only offer IPv6 when the real network has it. Otherwise dual-stack apps try IPv6 first, our
                // stack accepts the connection, the relay then fails, and the app never falls back to IPv4.
                if (underlyingHasIpv6()) {
                    addAddress("fd00:111:222::1", 64)
                    addRoute("::", 0)
                }
            }
            .apply { runCatching { addDisallowedApplication(packageName) } }
            .apply { applyDebugExclusions(this, intent) }
            .establish()
        if (tun == null) {
            fail(startId)
            return
        }
        val net = NativeNet()
        val h = runCatching { runBlocking {
            val route = routing.prepare()
            blocking.startEngine(net, tun.fd, MTU, route.profile, route.owners)
        } }.getOrDefault(0L)
        if (h == 0L) {
            tun.close()
            fail(startId)
            return
        }
        pfd = tun
        native = net
        handle = h
        sessionId = runBlocking { sessions.insert(Session(startedAt = System.currentTimeMillis(), endedAt = null, privilege = Privilege.NONE, coverageJson = "{}")) }
        running = true
        state.reset(CapturePhase.RUNNING)

        worker = Thread({ pollLoop(net, h, startId) }, "wayd-capture").also { it.start() }
    }

    /** True if the network the phone's traffic currently uses (Wi-Fi preferred, else any non-VPN) has an IPv6 default route. */
    private fun underlyingHasIpv6(): Boolean = runCatching {
        val cm = getSystemService(ConnectivityManager::class.java)
        val candidates = cm.allNetworks.mapNotNull { n -> cm.getNetworkCapabilities(n)?.let { n to it } }
            .filter { (_, c) ->
                !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
        val chosen = candidates.firstOrNull { (_, c) -> c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) }
            ?: candidates.firstOrNull()
        val lp = chosen?.let { cm.getLinkProperties(it.first) }
        lp != null && lp.routes.any { it.isDefaultRoute && it.destination.address is java.net.Inet6Address }
    }.getOrDefault(false)

    /**
     * Debug builds only: `--es exclude 192.168.1.5/32,...` keeps those prefixes out of the tunnel. Needed so a
     * wireless-adb session is not reset by the VPN capturing its established connection. Ignored in release builds.
     */
    private fun applyDebugExclusions(b: Builder, intent: Intent?) {
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        if (!debuggable || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        intent?.getStringExtra(EXTRA_EXCLUDE)?.split(',')?.forEach { cidr ->
            runCatching {
                val (addr, len) = cidr.trim().split('/')
                b.excludeRoute(IpPrefix(java.net.InetAddress.getByName(addr), len.toInt()))
            }
        }
    }

    private inner class BatchSink : CaptureSink {
        val flowBuf = ArrayList<Flow>()
        val dnsBuf = ArrayList<DnsRecord>()
        val withMessages = ArrayList<Pair<Flow, List<Message>>>()
        override fun flow(f: Flow) { flowBuf += f }
        override fun flowWithMessages(f: Flow, messages: List<Message>) { withMessages += f to messages }
        override fun dns(d: DnsRecord) { dnsBuf += d }

        fun flush() {
            if (flowBuf.isEmpty() && dnsBuf.isEmpty() && withMessages.isEmpty()) return
            val f = ArrayList(flowBuf)
            val d = ArrayList(dnsBuf)
            val m = ArrayList(withMessages)
            flowBuf.clear()
            dnsBuf.clear()
            withMessages.clear()
            runBlocking {
                if (f.isNotEmpty()) flows.insertAll(f)
                for ((flow, msgs) in m) {
                    val id = flows.insert(flow)
                    messageDao.insertAll(msgs.map { it.copy(flowId = id) })
                }
                if (d.isNotEmpty()) dns.insertAll(d)
            }
        }
    }

    private fun pollLoop(net: NativeNet, h: Long, startId: Int) {
        val sink = BatchSink()
        // Research flavor only: switch TLS interception on if the user consented and chose apps.
        val provider = interceptHook.provider
        val mitm = runCatching { provider?.config() }.getOrNull()
        val active = mitm != null && runCatching {
            net.nativeConfigureMitm(h, mitm.certPem, mitm.keyPem, mitm.excludedHosts.joinToString(","))
        }.getOrDefault(false)
        // Seed the address → name memory from the last day of recorded connections, so apps that reuse cached addresses after a
        // VPN restart (no new DNS query to see) still get a name. Best effort: an empty map is the old behaviour.
        val names = DnsIpMap()
        runCatching { flows.namedAddresses(System.currentTimeMillis() - DnsIpMap.LEARNED_MS, 4000).forEach { names.learn(it.dstIp, it.host, it.startAt) } }
        val t = FlowTracker(
            sessionId, AndroidUidResolver(this), sink, AndroidCaptureEnv(this),
            gate = if (active) provider?.gate()?.let { gate ->
                InterceptGate { pkg, proto, port -> recording.window.enabled && gate.allow(pkg, proto, port) }
            } else null,
            reply = { id, allow -> net.nativeDecide(h, id, allow) },
            policyOwner = blocking::owner,
            policyHost = blocking::host,
            recording = { recording.window },
            country = routing::country,
            dnsMap = names,
        )
        val buf = ByteArray(POLL_BUF)
        var lastFlush = SystemClock.elapsedRealtime()
        var routeStats = RouteStats()
        var lastNotify = 0L
        val power = getSystemService(android.os.PowerManager::class.java)
        try {
            while (running) {
                val n = net.nativePoll(h, buf, 250)
                if (n < 0) break
                if (n > 0) {
                    for (ev in NativeEvents.decode(buf, n)) {
                        state.observe(ev)
                        if (ev is NativeEvent.Route) routeStats = routeStats.add(ev.kind)
                        // One bad flow must not stop recording; nothing about the flow is logged.
                        runCatching { t.onEvent(ev) }
                    }
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lastFlush >= FLUSH_MS) {
                    sink.flush()
                    state.set(t.stats())
                    state.setRoutes(routeStats)
                    state.publishConnections()
                    lastFlush = now
                    // Nobody reads the notification with the screen off; skip the binder call until it is on again.
                    if (now - lastNotify >= NOTIFY_MS && power.isInteractive) {
                        val s = t.stats()
                        notify(s.flows, s.apps)
                        lastNotify = now
                    }
                }
            }
        } finally {
            try {
                t.finishAll()
                sink.flush()
                state.set(t.stats())
                state.setRoutes(routeStats)
                state.publishConnections()
            } finally {
                runBlocking { blocking.stopEngine() }
                if (running) {
                    running = false
                    state.set(CapturePhase.ERROR)
                    finish(startId)
                }
            }
        }
    }

    private fun stopCapture(startId: Int?) {
        // Revoke, package change and destroy stop only what runs: after an ordinary stop, the destroy that follows must
        // not set the shared state to IDLE while a new service instance is already starting.
        if (startId == null && !running && pfd == null) return
        val wasRunning = running
        running = false
        worker?.join(2_000)
        worker = null
        // The polling thread owns destruction, even if its final DB flush outlasts the bounded join.
        handle = 0L
        native = null
        pfd?.close()
        pfd = null
        if (wasRunning && sessionId != 0L) {
            runBlocking { sessions.end(sessionId, System.currentTimeMillis()) }
            sessionId = 0L
        }
        state.set(CapturePhase.IDLE)
        finish(startId)
    }

    private fun fail(startId: Int) {
        state.set(CapturePhase.ERROR)
        finish(startId)
    }

    @Volatile private var shown: Triple<Int, Int, Boolean>? = null

    /** Posts the foreground notification at start. Falls back gracefully if the OS refuses the service type. */
    private fun promote(flowCount: Int, appCount: Int) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.capture_channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val n = buildNotification(flowCount, appCount)
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            } else {
                startForeground(NOTIF_ID, n)
            }
        }.onFailure {
            runCatching { nm.notify(NOTIF_ID, n) }
        }
        shown = Triple(flowCount, appCount, recording.window.enabled)
    }

    /** Refreshes the notification text only when something it shows has changed. */
    private fun notify(flowCount: Int, appCount: Int) {
        val next = Triple(flowCount, appCount, recording.window.enabled)
        if (next == shown) return
        shown = next
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(flowCount, appCount)) }
    }

    private fun buildNotification(flowCount: Int, appCount: Int): Notification {
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val stop = PendingIntent.getService(
            this, 1, Intent(this, WaydVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(if (recording.window.enabled) R.string.capture_notif_title else R.string.capture_notif_processing))
            .setContentText(getString(R.string.capture_notif_text, flowCount, appCount))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.capture_notif_stop), stop)
            .build()
    }

    companion object {
        const val ACTION_START = "com.nathanhanapps.wayd.capture.START"
        const val ACTION_STOP = "com.nathanhanapps.wayd.capture.STOP"
        const val EXTRA_EXCLUDE = "exclude"
        private const val CHANNEL = "capture"
        private const val NOTIF_ID = 1
        private const val MTU = 1500
        private const val POLL_BUF = 512 * 1024
        private const val FLUSH_MS = 500L
        private const val NOTIFY_MS = 5_000L
    }
}
