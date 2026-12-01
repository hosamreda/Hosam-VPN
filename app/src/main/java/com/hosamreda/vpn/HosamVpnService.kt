package com.hosamreda.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import hev.htproxy.TProxyService
import java.io.File

class HosamVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.hosamreda.vpn.START"
        const val ACTION_STOP = "com.hosamreda.vpn.STOP"
        const val ACTION_LOCKDOWN = "com.hosamreda.vpn.LOCKDOWN"

        const val EXTRA_ENGINE = "engine"
        const val EXTRA_CONFIG_PATH = "config_path"
        const val EXTRA_MTU = "mtu"
        const val EXTRA_DNS1 = "dns1"
        const val EXTRA_DNS2 = "dns2"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SPLIT_MODE = "split_mode"
        const val EXTRA_SPLIT_APPS = "split_apps"
        const val EXTRA_ECO_BATTERY = "eco_battery"
        const val EXTRA_BLOCK_IPV6 = "block_ipv6"
        const val EXTRA_LOCKDOWN_REASON = "lockdown_reason"

        private const val CHANNEL_ID = "hosam_reda_vpn_channel"
        private const val ALERT_CHANNEL_ID = "hosam_reda_vpn_alerts"
        private const val NOTIF_ID = 10809
        private const val ALERT_NOTIF_ID = 10899

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isLockedDown: Boolean = false
            private set

        @Volatile
        var instance: HosamVpnService? = null
            private set

        fun startVpn(
            ctx: Context,
            engine: String,
            configPath: String,
            mtu: Int,
            dns1: String,
            dns2: String,
            title: String,
            splitMode: String,
            splitApps: List<String>,
            ecoBattery: Boolean = true,
            blockIpv6Leak: Boolean = true
        ) {
            val intent = Intent(ctx, HosamVpnService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_ENGINE, engine)
                putExtra(EXTRA_CONFIG_PATH, configPath)
                putExtra(EXTRA_MTU, mtu)
                putExtra(EXTRA_DNS1, dns1)
                putExtra(EXTRA_DNS2, dns2)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SPLIT_MODE, splitMode)
                putExtra(EXTRA_ECO_BATTERY, ecoBattery)
                putExtra(EXTRA_BLOCK_IPV6, blockIpv6Leak)
                putStringArrayListExtra(EXTRA_SPLIT_APPS, ArrayList(splitApps))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }

        // BLACKHOLE KILL-SWITCH LOCKDOWN: Drops 100% of device traffic inside TUN so ZERO bytes leak to main balance!
        fun triggerLockdown(ctx: Context, reason: String) {
            val intent = Intent(ctx, HosamVpnService::class.java).apply {
                action = ACTION_LOCKDOWN
                putExtra(EXTRA_LOCKDOWN_REASON, reason)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }

        fun stopVpn(ctx: Context) {
            val intent = Intent(ctx, HosamVpnService::class.java).apply {
                action = ACTION_STOP
            }
            ctx.startService(intent)
        }
    }

    private var tunInterface: ParcelFileDescriptor? = null
    private var coreProcess: Process? = null
    private var tproxyActive: Boolean = false
    private var powerReceiverRegistered: Boolean = false

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> HosamEngine.setScreenState(false)
                Intent.ACTION_SCREEN_ON -> HosamEngine.setScreenState(true)
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                    val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                    HosamEngine.setPowerSaveMode(pm?.isPowerSaveMode == true)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannels()
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            ContextCompat.registerReceiver(this, powerReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            powerReceiverRegistered = true
        } catch (_: Throwable) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                shutdownTunnel()
                isLockedDown = false
                cancelAlertNotification()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_LOCKDOWN -> {
                val reason = intent.getStringExtra(EXTRA_LOCKDOWN_REASON)
                    ?: "نفدت كوتة الباقة أو توقف هوست الباقة — تم إيقاف الإنترنت لحماية رصيدك الأساسي!"
                startForeground(NOTIF_ID, buildNotification("🛑 قفل الحماية نشط: تم إيقاف الإنترنت لحماية رصيدك"))
                Thread {
                    engageBlackholeLockdown(reason)
                }.start()
                return START_STICKY
            }
            ACTION_START -> {
                val engine = intent.getStringExtra(EXTRA_ENGINE) ?: "xray"
                val configPath = intent.getStringExtra(EXTRA_CONFIG_PATH) ?: ""
                val mtu = intent.getIntExtra(EXTRA_MTU, 1400).coerceIn(1280, 1500)
                val dns1 = intent.getStringExtra(EXTRA_DNS1) ?: "1.1.1.1"
                val dns2 = intent.getStringExtra(EXTRA_DNS2) ?: "8.8.8.8"
                val title = intent.getStringExtra(EXTRA_TITLE) ?: "متصل عبر Hosam Reda VPN"
                val splitMode = intent.getStringExtra(EXTRA_SPLIT_MODE) ?: "bypass_selected"
                val ecoBattery = intent.getBooleanExtra(EXTRA_ECO_BATTERY, true)
                val blockIpv6 = intent.getBooleanExtra(EXTRA_BLOCK_IPV6, true)
                val splitApps = intent.getStringArrayListExtra(EXTRA_SPLIT_APPS) ?: arrayListOf()

                isLockedDown = false
                cancelAlertNotification()
                startForeground(NOTIF_ID, buildNotification("جاري تأسيس النفق الآمن..."))
                Thread {
                    val ok = launchCoreAndTun(engine, configPath, mtu, dns1, dns2, splitMode, splitApps, ecoBattery, blockIpv6)
                    if (ok) {
                        val ecoBadge = if (ecoBattery) " 🔋" else ""
                        updateNotification("$title$ecoBadge")
                    } else {
                        shutdownTunnel()
                        HosamEngine.onVpnFailed()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }.start()
                return START_STICKY
            }
        }
        return START_NOT_STICKY
    }

    // Holds the Android TUN interface with 0.0.0.0/0 & ::/0 pointing to a dead sink (NO core / NO outbound)
    // so Android CANNOT fall back to direct mobile data and drain main balance!
    private fun engageBlackholeLockdown(reason: String) {
        shutdownTunnel()
        try {
            val builder = Builder()
                .setSession("Hosam Reda VPN — Kill-Switch")
                .setMtu(1400)
                .addAddress("10.254.0.1", 30)
                .addRoute("0.0.0.0", 0)
                .addDnsServer("10.254.0.2")
            try {
                builder.addAddress("fd00:10:254::1", 126)
                builder.addRoute("::", 0)
            } catch (_: Throwable) {}
            try { builder.addDisallowedApplication(packageName) } catch (_: Throwable) {}

            val pfd = builder.establish()
            if (pfd != null) {
                tunInterface = pfd
                isRunning = false
                isLockedDown = true
                updateNotification("🛑 تم إيقاف الإنترنت تلقائياً لحماية رصيدك الأساسي!")
                postUrgentAlertNotification(reason)
                HosamEngine.addLog("🛑 [Kill-Switch] $reason")
            }
        } catch (ex: Throwable) {
            HosamEngine.addLog("⚠️ تعذر تفعيل قفل الحماية: ${ex.message}")
        }
    }

    private fun launchCoreAndTun(
        engine: String,
        configPath: String,
        mtu: Int,
        dns1: String,
        dns2: String,
        splitMode: String,
        splitApps: List<String>,
        ecoBattery: Boolean,
        blockIpv6Leak: Boolean
    ): Boolean {
        shutdownTunnel()
        try {
            val nativeDir = applicationInfo.nativeLibraryDir
            val binName = if (engine == "singbox") "libsingbox.so" else "libxray.so"
            val coreBin = File(nativeDir, binName)
            if (!coreBin.exists()) {
                HosamEngine.addLog("❌ ملف النواة $binName غير موجود داخل حزمة APK")
                return false
            }

            val pb = ProcessBuilder(coreBin.absolutePath, "run", "-c", configPath)
            pb.directory(filesDir)
            pb.redirectErrorStream(true)
            val env = pb.environment()
            env["XRAY_LOCATION_ASSET"] = filesDir.absolutePath
            if (ecoBattery) {
                env["GOGC"] = "45"
                env["GOMEMLIMIT"] = "38MiB"
                env["GOMAXPROCS"] = "2"
            } else {
                env["GOGC"] = "80"
                env["GOMEMLIMIT"] = "64MiB"
            }

            val proc = pb.start()
            coreProcess = proc

            Thread {
                try {
                    proc.inputStream.bufferedReader().forEachLine { line ->
                        if (line.isNotBlank()) HosamEngine.recordCoreStderr(line)
                    }
                } catch (_: Throwable) {}
            }.start()

            if (!HosamEngine.waitForLocalPort(10809, 4500)) {
                HosamEngine.addLog("❌ لم تستجب النواة على المنفذ المحلي 10809")
                return false
            }

            val ipv4Regex = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")
            val builder = Builder()
                .setSession("Hosam Reda VPN")
                .setMtu(mtu)
                .addAddress("10.254.0.1", 30)
                .addDnsServer(if (ipv4Regex.matches(dns1)) dns1 else "1.1.1.1")

            if (ipv4Regex.matches(dns2) && dns2 != dns1) {
                try { builder.addDnsServer(dns2) } catch (_: Throwable) {}
            }

            // CRITICAL FIX: Capture IPv6 (::/0) inside TUN to prevent IPv6 mobile-data leaks to main balance!
            if (blockIpv6Leak) {
                try {
                    builder.addAddress("fd00:10:254::1", 126)
                    builder.addRoute("::", 0)
                } catch (_: Throwable) {}
            }

            try { builder.addDisallowedApplication(packageName) } catch (_: Throwable) {}

            if (splitApps.isNotEmpty()) {
                if (splitMode == "only_selected") {
                    for (pkg in splitApps) {
                        if (pkg != packageName) {
                            try { builder.addAllowedApplication(pkg) } catch (_: Throwable) {}
                        }
                    }
                } else {
                    for (pkg in splitApps) {
                        try { builder.addDisallowedApplication(pkg) } catch (_: Throwable) {}
                    }
                }
            }

            if (TProxyService.isNativeLoaded) {
                builder.addRoute("0.0.0.0", 0)
                val pfd = builder.establish() ?: return false
                tunInterface = pfd

                val stackSize = if (ecoBattery) 40960 else 81920
                val rwTimeout = if (ecoBattery) 45000 else 60000
                val logLvl = if (ecoBattery) "error" else "warn"

                val tproxyYaml = File(filesDir, "tproxy.yml")
                val yamlTxt = buildString {
                    appendLine("tunnel:")
                    appendLine("  mtu: $mtu")
                    appendLine("socks5:")
                    appendLine("  port: 10808")
                    appendLine("  address: 127.0.0.1")
                    appendLine("  udp: 'udp'")
                    appendLine("misc:")
                    appendLine("  task-stack-size: $stackSize")
                    appendLine("  connect-timeout: 5000")
                    appendLine("  read-write-timeout: $rwTimeout")
                    appendLine("  log-file: stderr")
                    appendLine("  log-level: $logLvl")
                }
                tproxyYaml.writeText(yamlTxt)
                TProxyService.TProxyStartService(tproxyYaml.absolutePath, pfd.fd)
                tproxyActive = true
                val ipv6Tag = if (blockIpv6Leak) " + حماية تسريب IPv6" else ""
                HosamEngine.addLog("🛡️ نفق Hosam Reda VPN TUN الشامل نشط$ipv6Tag ✅")
            } else {
                builder.addRoute("10.254.0.0", 30)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", 10809))
                }
                val pfd = builder.establish() ?: return false
                tunInterface = pfd
                HosamEngine.addLog("🛡️ تم تفعيل نفق Hosam Reda VPN (وضع البروكسي المحلي :10809) ✅")
            }

            isRunning = true
            isLockedDown = false
            return true
        } catch (ex: Throwable) {
            HosamEngine.addLog("❌ خطأ تشغيل VpnService: ${ex.message}")
            return false
        }
    }

    private fun shutdownTunnel() {
        isRunning = false
        if (tproxyActive && TProxyService.isNativeLoaded) {
            tproxyActive = false
            try { TProxyService.TProxyStopService() } catch (_: Throwable) {}
        }
        try { tunInterface?.close() } catch (_: Throwable) {}
        tunInterface = null
        try { coreProcess?.destroy() } catch (_: Throwable) {}
        try { coreProcess?.destroyForcibly() } catch (_: Throwable) {}
        coreProcess = null
    }

    override fun onRevoke() {
        shutdownTunnel()
        isLockedDown = false
        HosamEngine.onVpnRevoked()
        super.onRevoke()
    }

    override fun onDestroy() {
        shutdownTunnel()
        isLockedDown = false
        if (powerReceiverRegistered) {
            powerReceiverRegistered = false
            try { unregisterReceiver(powerReceiver) } catch (_: Throwable) {}
        }
        instance = null
        super.onDestroy()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(CHANNEL_ID, "Hosam Reda VPN", NotificationManager.IMPORTANCE_LOW)
            ch.description = "حالة اتصال Hosam Reda VPN"
            nm?.createNotificationChannel(ch)

            val alertCh = NotificationChannel(ALERT_CHANNEL_ID, "تنبيهات حماية الباقة والرصيد", NotificationManager.IMPORTANCE_HIGH)
            alertCh.description = "إنذار عاجل عند نفاد الباقة وتفعيل قفل إيقاف الإنترنت"
            nm?.createNotificationChannel(alertCh)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, HosamVpnService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Hosam Reda VPN v3.0")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, if (isLockedDown) "فك القفل" else "فصل الاتصال", stopIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(NOTIF_ID, buildNotification(text))
    }

    private fun postUrgentAlertNotification(reason: String) {
        val openIntent = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 3, Intent(this, HosamVpnService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setContentTitle("🛑 إنذار حماية الباقة — Hosam Reda VPN")
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "فك القفل الآن", stopIntent)
            .build()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(ALERT_NOTIF_ID, n)
    }

    private fun cancelAlertNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(ALERT_NOTIF_ID)
    }
}
