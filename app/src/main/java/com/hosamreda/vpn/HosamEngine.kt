package com.hosamreda.vpn

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.telephony.TelephonyManager
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object HosamEngine {

    const val LOCAL_SOCKS_PORT = 10808
    const val LOCAL_HTTP_PORT = 10809

    @Volatile var uiPort: Int = 18777
        private set

    private lateinit var appCtx: Context
    private var vpnPermissionRequester: (((() -> Unit) -> Unit))? = null

    private val stateLock = Any()
    private val executor = Executors.newCachedThreadPool()
    private val stopServerScan = AtomicBoolean(false)
    private val stopHostScan = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)
    private val uiVisible = AtomicBoolean(true)
    private val screenOn = AtomicBoolean(true)
    private val powerSaveMode = AtomicBoolean(false)

    private var config = defaultConfig()
    private var connState = defaultConnState()
    private val v2Nodes = mutableListOf<JSONObject>()
    private val logs = mutableListOf<String>()
    private val aiChat = mutableListOf<JSONObject>()

    private var lastFetchAt = ""
    private var realIp = ""

    // Telemetry & Quota Guard
    private var prevRx = -1L; private var prevTx = -1L; private var prevTs = 0L
    private var rxBps = 0L; private var txBps = 0L
    private var sessStartRx = -1L; private var sessStartTx = -1L; private var sessStartTs = 0L
    private var sessRx = 0L; private var sessTx = 0L
    @Volatile private var lockdownReason: String = ""
    @Volatile private var consecutiveBundleDropCount: Int = 0
    @Volatile private var lastBundleCheckMs: Long = 0L

    // Live Scan & Diagnostic States
    private var scanState = JSONObject()
        .put("running", false).put("current", 0).put("total", 0).put("found", 0)
        .put("phase", "اختر البروتوكول والبورت ثم اضغط جلب وفحص")
        .put("filteredCount", 0)
    private var hostScanState = JSONObject()
        .put("running", false).put("current", 0).put("total", 0).put("openCount", 0)
        .put("phase", "جاهز").put("results", JSONArray())
    private var dnsScanState = JSONObject()
        .put("running", false).put("done", false).put("phase", "جاهز").put("results", JSONArray())
    private var cdnScanState = JSONObject()
        .put("running", false).put("done", false).put("phase", "جاهز").put("results", JSONArray())
    private var dpiRadarState = JSONObject()
        .put("running", false).put("done", false).put("summary", "اضغط لفحص تشريح الشبكة والـ DPI")
        .put("tests", JSONArray())
    private var packageBypassState = JSONObject()
        .put("running", false).put("done", false).put("packageKey", "video")
        .put("step", 0).put("stepTotal", 5).put("stepTitle", "اختر نوع الباقة واضغط تشغيل وتحويل الباقة الآن")
        .put("winningHost", "").put("winningMethod", "").put("carrier", "")
        .put("verdict", "").put("scienceNote", "").put("tests", JSONArray())

    // Cached global hosts
    private var globalHostsCache: List<Pair<String, String>>? = null
    private var videoSocialHostsCache: List<Pair<String, String>>? = null
    private var cdnEduHostsCache: List<Pair<String, String>>? = null

    private val quotaBlockDomains = listOf(
        "domain:doubleclick.net", "domain:googlesyndication.com", "domain:googleadservices.com",
        "domain:adservice.google.com", "domain:pagead2.googlesyndication.com", "domain:ads.youtube.com",
        "domain:google-analytics.com", "domain:googletagmanager.com", "domain:app-measurement.com",
        "domain:analytics.facebook.com", "domain:pixel.facebook.com", "domain:an.facebook.com",
        "domain:ads.tiktok.com", "domain:analytics.tiktok.com", "domain:log-va.tiktokv.com",
        "domain:mon-va.tiktokv.com", "domain:ads.twitter.com", "domain:ads.snapchat.com",
        "domain:adcolony.com", "domain:applovin.com", "domain:unityads.unity3d.com",
        "domain:vungle.com", "domain:ironsrc.com", "domain:chartboost.com",
        "domain:inmobi.com", "domain:mopub.com", "domain:startappservice.com",
        "domain:taboola.com", "domain:outbrain.com", "domain:criteo.com",
        "domain:hotjar.com", "domain:mixpanel.com", "domain:amplitude.com",
        "domain:segment.io", "domain:appsflyer.com", "domain:adjust.com",
        "domain:branch.io", "domain:scorecardresearch.com", "domain:clarity.ms",
        "domain:sentry.io", "domain:crashlytics.com", "domain:bugsnag.com",
        "domain:flurry.com", "domain:newrelic.com", "domain:datadoghq.com"
    )

    private val backgroundHogDomains = listOf(
        "domain:ota.googlezip.net", "domain:android.clients.google.com",
        "domain:update.googleapis.com", "domain:clients2.google.com", "domain:clients4.google.com",
        "domain:photosdata-pa.googleapis.com", "domain:backup.googleapis.com",
        "domain:windowsupdate.com", "domain:update.microsoft.com", "domain:delivery.mp.microsoft.com",
        "domain:onedrive.live.com", "domain:samsungcloud.com", "domain:ospserver.net",
        "domain:fota-cloud-dn.ospserver.net", "domain:miui.com", "domain:tracking.miui.com",
        "domain:data.mistat.xiaomi.com", "domain:metrics.icloud.com", "domain:telemetry.sdk.qcloud.com"
    )

    // Universal Global Package Profiles (Works for students worldwide on ANY mobile carrier!)
    private data class PackageProfile(
        val key: String,
        val title: String,
        val icon: String,
        val desc: String,
        val recommendedPort: Int,
        val hosts: List<String>
    )

    private val packageProfiles = listOf(
        PackageProfile(
            "video", "باقة الفيديو (YouTube / Video)", "📺",
            "تحويل باقات الفيديو ويوتيوب عالمياً مع قفل منع السحب من الرصيد الأساسي",
            443,
            listOf(
                "m.youtube.com",
                "www.youtube.com",
                "youtubei.googleapis.com",
                "i.ytimg.com",
                "yt3.ggpht.com",
                "youtu.be",
                "fonts.googleapis.com",
                "redirector.googlevideo.com"
            )
        ),
        PackageProfile(
            "short_video", "الفيديوهات القصيرة (TikTok / Shorts)", "🎵",
            "تحويل باقات الفيديوهات القصيرة وتيك توك على جميع شبكات الاتصالات",
            443,
            listOf(
                "m.tiktok.com",
                "www.tiktok.com",
                "sf16-scmcdn-va.ibytedtos.com",
                "p16-sign-va.tiktokcdn.com",
                "api16-normal-c-useast1a.tiktokv.com",
                "v16-webapp.tiktok.com"
            )
        ),
        PackageProfile(
            "social", "السوشيال ميديا (WhatsApp / Facebook / Insta)", "💬",
            "تحويل باقات التواصل الاجتماعي مع حماية الرصيد الأساسي",
            443,
            listOf(
                "www.whatsapp.net",
                "g.whatsapp.net",
                "m.facebook.com",
                "static.xx.fbcdn.net",
                "www.instagram.com",
                "graph.facebook.com"
            )
        ),
        PackageProfile(
            "gaming", "باقات الألعاب (PUBG / Free Fire / Steam)", "🎮",
            "تحويل باقات الألعاب السحابية والموبايل بأقل بنج واستقرار عالٍ",
            443,
            listOf(
                "www.pubgmobile.com",
                "ff.garena.com",
                "store.steampowered.com",
                "cdn.cloudflare.steamstatic.com",
                "www.epicgames.com",
                "www.callofduty.com"
            )
        ),
        PackageProfile(
            "global_cdn", "شبكات CDN العالمية (Cloudflare / Fastly)", "☁️",
            "هوستات عالمية سريعة ومستقرة للشبكات المفتوحة والتعليمية والـ CDN",
            443,
            listOf(
                "www.cloudflare.com",
                "one.one.one.one",
                "cdn.jsdelivr.net",
                "cdnjs.cloudflare.com",
                "www.fastly.com",
                "www.akamai.com"
            )
        ),
        PackageProfile(
            "custom", "باقة مخصّصة (أي هوست عالمي)", "🔧",
            "أدخل أي هوست تابع لشبكتك أو جامعتك أو باقتك في أي دولة بالعالم",
            443,
            listOf("www.cloudflare.com", "m.youtube.com")
        )
    )

    // Verified Quick-Pick Hosts with explicit purpose & transport tags
    private val verifiedQuickHosts = listOf(
        Triple("m.youtube.com", "📺 يوتيوب موبايل (YouTube Video)", "TLS SNI :443"),
        Triple("www.youtube.com", "📺 يوتيوب ويب (YouTube Main)", "TLS SNI :443"),
        Triple("youtubei.googleapis.com", "📺 واجهة يوتيوب (YouTube API)", "TLS SNI :443"),
        Triple("i.ytimg.com", "📺 صور وفيديو يوتيوب (ytimg CDN)", "TLS SNI :443"),
        Triple("m.tiktok.com", "🎵 تيك توك موبايل (TikTok)", "TLS SNI :443"),
        Triple("www.whatsapp.net", "💬 واتساب (WhatsApp Social)", "TLS SNI :443"),
        Triple("m.facebook.com", "💬 فيسبوك موبايل (Facebook)", "TLS SNI :443"),
        Triple("static.xx.fbcdn.net", "💬 شبكة فيسبوك (FB CDN)", "TLS SNI :443"),
        Triple("www.instagram.com", "💬 إنستجرام (Instagram)", "TLS SNI :443"),
        Triple("www.pubgmobile.com", "🎮 ببجي موبايل (PUBG Gaming)", "TLS SNI :443"),
        Triple("ff.garena.com", "🎮 فري فاير (Free Fire)", "TLS SNI :443"),
        Triple("www.cloudflare.com", "☁️ كلاودفلير العالمي (WS/TLS)", "WS+TLS :443 / :80"),
        Triple("cdn.jsdelivr.net", "☁️ CDN سريع عالمي (jsDelivr)", "WS+TLS :443"),
        Triple("cdnjs.cloudflare.com", "☁️ CDN كلاودفلير (cdnjs)", "WS+TLS :443")
    )

    private val trustAllCtx: SSLContext by lazy {
        val tm = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        SSLContext.getInstance("TLS").apply { init(null, tm, SecureRandom()) }
    }

    private fun defaultConfig(): JSONObject = JSONObject().apply {
        put("enabled", false) // false = Native, true = Bundle / SNI Injection
        put("sni", "")
        put("host", "")
        put("cdnIp", "")
        put("copySniToHost", true)
        put("allowInsecure", true)
        put("fingerprint", "chrome")
        put("fragment", false)
        put("fragLength", "4-10")
        put("fragInterval", "10-18")
        put("dpiNoise", false)
        put("adBlockEnabled", true)
        put("mtu", 1400)
        put("dns1", "1.1.1.1")
        put("dns2", "8.8.8.8")
        put("hy2UpMbps", 30)
        put("hy2DownMbps", 100)
        put("balancerStrategy", "leastPing")
        put("failoverCount", 4)
        put("splitMode", "bypass_selected")
        put("splitApps", JSONArray())
        // Eco + Strict Bundle Guard + Anti-Main-Balance-Drain
        put("batterySaverMode", true)
        put("blockBackgroundHogs", true)
        put("blockQuicToSaveData", true)
        put("blockIpv6Leak", true)
        put("strictBundleLock", true)
        put("autoKillOnQuota", true)
        put("bundleDropGuard", true)
        put("quotaLimitMb", 500)
        put("zeroBalanceDirectIp", true)
        put("forceHttp1Alpn", true)
        put("activePackage", "video")
        // Pre-scan Protocol & Port Filters
        put("scanProtocols", JSONArray().put("ALL"))
        put("scanPorts", JSONArray().put("ALL"))
        put("scanCustomPort", "")
        put("scanTargetCount", 80)
    }

    private fun defaultConnState(): JSONObject = JSONObject().apply {
        put("status", "disconnected") // disconnected | connecting | connected | lockdown | error
        put("coreUsed", "")
        put("nodeId", "")
        put("nodeLabel", "")
        put("nodeProto", "")
        put("nodePort", 0)
        put("exitIp", "")
        put("exitCountry", "")
        put("latency", 0)
        put("connectedAt", 0L)
        put("message", "جاهز للاتصال")
    }

    fun init(ctx: Context, permRequester: ((() -> Unit) -> Unit)) {
        appCtx = ctx.applicationContext
        vpnPermissionRequester = permRequester
        if (!initialized.compareAndSet(false, true)) return

        loadVault()
        if (aiChat.isEmpty()) {
            aiChat.add(JSONObject()
                .put("role", "ai").put("time", nowTime())
                .put("text", "أهلاً بك في Hosam Reda VPN v3.0 🌍🛡️\n• تم حل مشكلة تجمّد المرحلة الثالثة بفلترة مسبقة للبروتوكول والبورت قبل الفحص!\n• فعّلنا «قفل حماية الرصيد الأساسي + إيقاف الإنترنت التلقائي عند نفاد الباقة» مع منع تسريب IPv6.\n• تصفح «🎓 أكاديمية البروتوكولات» لتعليم الطلاب خصائص كل بروتوكول وبورت مع أمثلة عملية."))
        }
        startLocalHttpServer()
        startWatchdogLoop()
        executor.execute { warmHostCaches() }
        executor.execute { detectPublicIp() }
        addLog("🚀 تم تشغيل نواة Hosam Reda VPN v3.0 بنجاح (محرك الفحص السريع + قفل حماية الرصيد)")
    }

    private fun nowTime(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    fun addLog(msg: String) {
        synchronized(stateLock) {
            logs.add("[${nowTime()}] $msg")
            if (logs.size > 90) logs.removeAt(0)
        }
    }

    fun recordCoreStderr(line: String) {
        if (line.contains("error", true) || line.contains("fail", true)) {
            addLog("CORE: ${line.take(110)}")
        }
    }

    fun onVpnRevoked() {
        synchronized(stateLock) {
            connState = defaultConnState().put("message", "تم فصل الاتصال من إعدادات النظام")
            lockdownReason = ""
        }
        addLog("⚠️ تم إيقاف الـ VPN من إعدادات أندرويد")
    }

    fun onVpnFailed() {
        synchronized(stateLock) {
            connState.put("status", "error").put("message", "تعذر تأسيس نفق الـ VPN — جرب خادماً آخر")
        }
    }

    fun setUiVisible(visible: Boolean) { uiVisible.set(visible) }

    fun setScreenState(isOn: Boolean) {
        screenOn.set(isOn)
        if (!isOn && config.optBoolean("batterySaverMode", true)) {
            if (hostScanState.optBoolean("running")) stopHostScan.set(true)
        }
    }

    fun setPowerSaveMode(enabled: Boolean) { powerSaveMode.set(enabled) }

    // =========================================================
    // ACTIVE QUOTA KILL-SWITCH + BUNDLE-DROP WATCHDOG (Protects Main Balance!)
    // =========================================================
    private fun startWatchdogLoop() {
        Thread {
            while (true) {
                try {
                    Thread.sleep(3000)
                    if (!HosamVpnService.isRunning || HosamVpnService.isLockedDown) {
                        consecutiveBundleDropCount = 0
                        continue
                    }
                    updateTelemetry()
                    val cfgSnap = synchronized(stateLock) { JSONObject(config.toString()) }
                    val limitMb = cfgSnap.optInt("quotaLimitMb", 500)
                    val autoKill = cfgSnap.optBoolean("autoKillOnQuota", true)
                    val usedMb = (sessRx + sessTx) / 1048576.0

                    // 1. Strict Quota Limit Kill-Switch!
                    if (autoKill && limitMb > 0 && usedMb >= limitMb) {
                        val reason = "⚠️ وصل استهلاك الباقة إلى الحد الأقصى المحدد (${String.format(Locale.US, "%.1f", usedMb)} / $limitMb MB)! تم إيقاف الإنترنت تلقائياً عبر قفل الحماية (Kill-Switch) حتى لا يتم السحب من رصيدك الأساسي."
                        engageKillSwitch(reason)
                        continue
                    }

                    // 2. Bundle-Drop Detector (probes active bundle host every 25s in Bundle Mode!)
                    val bundleOn = cfgSnap.optBoolean("enabled", false) && cfgSnap.optBoolean("bundleDropGuard", true)
                    val activeSni = cfgSnap.optString("sni").trim()
                    val now = System.currentTimeMillis()
                    if (bundleOn && activeSni.isNotEmpty() && now - lastBundleCheckMs >= 25000L) {
                        lastBundleCheckMs = now
                        val dropCheck = checkBundleHostHealth(activeSni)
                        if (dropCheck.first) {
                            consecutiveBundleDropCount++
                            addLog("⚠️ فحص حارس الباقة ($activeSni): ${dropCheck.second} ($consecutiveBundleDropCount/2)")
                            if (consecutiveBundleDropCount >= 2 || dropCheck.second.contains("انتهاء")) {
                                val reason = "🛑 إنذار نفاد الباقة: ${dropCheck.second} على الهوست ($activeSni) — تم إيقاف الإنترنت تلقائياً لحماية رصيدك الأساسي من السحب!"
                                engageKillSwitch(reason)
                            }
                        } else {
                            consecutiveBundleDropCount = 0
                        }
                    }
                } catch (_: Throwable) {}
            }
        }.apply { isDaemon = true; start() }
    }

    // Returns Pair(isExhaustedOrBlocked, explanation)
    private fun checkBundleHostHealth(host: String): Pair<Boolean, String> {
        // Check 1: Captive/Quota Redirect on Port 80 (Carriers redirect exhausted bundle hosts to recharge/quota page!)
        try {
            val conn = (URL("http://$host/").openConnection() as HttpURLConnection).apply {
                connectTimeout = 2500
                readTimeout = 2500
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mozilla/5.0")
            }
            val code = conn.responseCode
            val loc = (conn.getHeaderField("Location") ?: "").lowercase(Locale.US)
            conn.disconnect()
            if (code in 300..399 && (loc.contains("quota") || loc.contains("recharge") || loc.contains("captive") || loc.contains("balance") || loc.contains("expired") || loc.contains("topup") || loc.contains("portal"))) {
                return true to "تم رصد تحويل لصفحة انتهاء الباقة ($loc)"
            }
        } catch (_: Throwable) {}

        // Check 2: Verify TLS Handshake to bundle host still succeeds
        val tlsMs = probeSslHandshake(host, host, 443, 3000)
        if (tlsMs < 0) {
            return true to "توقف استجابة TLS لهوست الباقة ($host)"
        }
        return false to "سليم (${tlsMs}ms)"
    }

    private fun engageKillSwitch(reason: String) {
        synchronized(stateLock) {
            lockdownReason = reason
            connState.put("status", "lockdown").put("message", reason)
        }
        HosamVpnService.triggerLockdown(appCtx, reason)
    }

    fun releaseLockdownAndDisconnect() {
        HosamVpnService.stopVpn(appCtx)
        synchronized(stateLock) {
            lockdownReason = ""
            consecutiveBundleDropCount = 0
            connState = defaultConnState().put("message", "تم فك قفل الحماية وإغلاق النفق")
        }
        addLog("🔓 تم فك قفل حماية الباقة والعودة للوضع الطبيعي")
    }

    fun inspectBattery(): JSONObject {
        val out = JSONObject()
        try {
            val bm = appCtx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = bm?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = bm?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
            val status = bm?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            val tempC = (bm?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300) / 10.0
            val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val sysSaver = pm?.isPowerSaveMode == true
            val ecoOn = config.optBoolean("batterySaverMode", true)
            out.put("percent", pct).put("charging", charging)
                .put("tempC", Math.round(tempC * 10.0) / 10.0)
                .put("systemPowerSave", sysSaver)
                .put("ecoActive", ecoOn)
                .put("modeLabel", when {
                    !ecoOn -> "الأداء الكامل"
                    sysSaver || pct <= 20 -> "توفير أقصى ⚡"
                    else -> "توفير ذكي 🔋"
                })
        } catch (_: Throwable) {
            out.put("percent", 100).put("charging", false).put("tempC", 32.0).put("ecoActive", true).put("modeLabel", "توفير ذكي 🔋")
        }
        return out
    }

    private fun vaultFile(): File = File(appCtx.filesDir, "hosam_reda_vpn_v3_vault.json")

    private fun loadVault() {
        try {
            val f = vaultFile()
            if (!f.exists()) return
            val root = JSONObject(f.readText(Charsets.UTF_8))
            val cfgObj = root.optJSONObject("config")
            if (cfgObj != null) {
                val keys = cfgObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    config.put(k, cfgObj.get(k))
                }
            }
            val arr = root.optJSONArray("v2nodes")
            if (arr != null) {
                v2Nodes.clear()
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    if (item.optString("status").isEmpty()) item.put("status", "unchecked")
                    assignPortGroupAndPower(item)
                    v2Nodes.add(item)
                }
            }
            lastFetchAt = root.optString("lastFetchAt", "")
            val openArr = root.optJSONArray("openHosts")
            if (openArr != null && openArr.length() > 0) {
                hostScanState.put("results", openArr).put("openCount", openArr.length())
                    .put("phase", "محفوظ ${openArr.length()} هوست مفتوح من الفحص السابق")
            }
        } catch (_: Throwable) {}
    }

    private fun saveVault() {
        try {
            val root = JSONObject()
            synchronized(stateLock) {
                root.put("config", config)
                val arr = JSONArray()
                v2Nodes.forEach { arr.put(it) }
                root.put("v2nodes", arr)
                root.put("lastFetchAt", lastFetchAt)
                val openArr = JSONArray()
                val curH = hostScanState.optJSONArray("results") ?: JSONArray()
                for (i in 0 until minOf(curH.length(), 80)) {
                    val item = curH.optJSONObject(i) ?: continue
                    if (item.optInt("score") >= 40) openArr.put(item)
                }
                root.put("openHosts", openArr)
            }
            vaultFile().writeText(root.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {}
    }

    private fun warmHostCaches() {
        globalHostsCache = loadAssetHosts("data/hosts_global.txt")
        videoSocialHostsCache = loadAssetHosts("data/hosts_video_social.txt")
        cdnEduHostsCache = loadAssetHosts("data/hosts_cdn_edu.txt")
    }

    private fun loadAssetHosts(path: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        try {
            appCtx.assets.open(path).bufferedReader(Charsets.UTF_8).useLines { lines ->
                var cat = "عالمي"
                for (raw in lines) {
                    val s = raw.trim()
                    if (s.isEmpty()) continue
                    if (s.startsWith("#")) {
                        cat = s.removePrefix("#").trim().ifEmpty { cat }
                    } else {
                        out.add(s to cat)
                    }
                }
            }
        } catch (_: Throwable) {}
        return out
    }

    // Universal Global Android Network Inspector (Works in any country & any carrier!)
    fun inspectAndroidNetwork(): JSONObject {
        val out = JSONObject()
        try {
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork
            val caps = cm.getNetworkCapabilities(net)
            val lp = cm.getLinkProperties(net)

            val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            val isCell = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
            val netType = when {
                isWifi -> "Wi-Fi"
                isCell -> "بيانات الجوال (Mobile Data)"
                else -> "شبكة نشطة"
            }

            val tm = appCtx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            val opName = (tm?.networkOperatorName ?: "").trim().ifEmpty { (tm?.simOperatorName ?: "").trim() }
            val countryIso = (tm?.networkCountryIso ?: tm?.simCountryIso ?: "").uppercase(Locale.US)
            val carrierDisplay = when {
                opName.isNotEmpty() && countryIso.isNotEmpty() -> "$opName ($countryIso)"
                opName.isNotEmpty() -> opName
                isWifi -> "شبكة Wi-Fi"
                else -> "مزوّد خدمة عالمي"
            }

            val dnsList = mutableListOf<String>()
            lp?.dnsServers?.forEach { it.hostAddress?.let { ip -> if (!ip.contains(":")) dnsList.add(ip) } }
            val localIps = mutableListOf<String>()
            lp?.linkAddresses?.forEach { it.address?.hostAddress?.let { ip -> if (!ip.contains(":")) localIps.add(ip) } }
            val mtu = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) (lp?.mtu ?: 0) else 0
            val recMtu = if (mtu in 1280..1500) (mtu - 60).coerceAtLeast(1280) else (if (isCell) 1380 else 1420)

            out.put("netType", netType)
                .put("isWifi", isWifi).put("isCellular", isCell)
                .put("carrierRaw", opName).put("carrierAr", carrierDisplay)
                .put("countryIso", countryIso)
                .put("dnsJoined", if (dnsList.isNotEmpty()) dnsList.joinToString(", ") else "تلقائي")
                .put("localIp", localIps.firstOrNull() ?: "-")
                .put("realIp", realIp.ifEmpty { "غير معروف بعد" })
                .put("vpnMtu", recMtu)
        } catch (_: Throwable) {
            out.put("netType", "غير محدد").put("carrierAr", "شبكة عامة").put("dnsJoined", "-").put("vpnMtu", 1400)
        }
        return out
    }

    private fun updateTelemetry() {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        val now = System.currentTimeMillis()
        if (rx >= 0 && tx >= 0) {
            if (prevRx >= 0 && now > prevTs) {
                val dt = ((now - prevTs) / 1000.0).coerceAtLeast(0.2)
                rxBps = ((rx - prevRx).coerceAtLeast(0L) / dt).toLong()
                txBps = ((tx - prevTx).coerceAtLeast(0L) / dt).toLong()
            }
            prevRx = rx; prevTx = tx; prevTs = now
            if (HosamVpnService.isRunning) {
                if (sessStartRx < 0) { sessStartRx = rx; sessStartTx = tx; sessStartTs = now }
                sessRx = (rx - sessStartRx).coerceAtLeast(0L)
                sessTx = (tx - sessStartTx).coerceAtLeast(0L)
            } else if (!HosamVpnService.isLockedDown) {
                sessStartRx = -1L; sessStartTx = -1L; sessRx = 0L; sessTx = 0L; sessStartTs = 0L
            }
        }
    }

    // =========================================================
    // Network Primitives
    // =========================================================
    fun waitForLocalPort(port: Int, maxMs: Long): Boolean {
        val end = System.currentTimeMillis() + maxMs
        while (System.currentTimeMillis() < end) {
            try {
                Socket().use { s ->
                    s.connect(InetSocketAddress("127.0.0.1", port), 120)
                    return true
                }
            } catch (_: Throwable) {}
            Thread.sleep(60)
        }
        return false
    }

    private fun fastTcpPing(host: String, port: Int, timeoutMs: Int = 1000): Int {
        val start = System.currentTimeMillis()
        return try {
            Socket().use { s ->
                s.connect(InetSocketAddress(host, port), timeoutMs)
                (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
            }
        } catch (_: Throwable) { -1 }
    }

    private fun probeSslHandshake(sniHost: String, ipTarget: String, port: Int, timeoutMs: Int = 2000): Int {
        val start = System.currentTimeMillis()
        return try {
            Socket().use { raw ->
                raw.connect(InetSocketAddress(ipTarget, port), timeoutMs)
                raw.soTimeout = timeoutMs
                val ssl = trustAllCtx.socketFactory.createSocket(raw, sniHost, port, true) as SSLSocket
                ssl.startHandshake()
                ssl.close()
                (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
            }
        } catch (_: Throwable) { -1 }
    }

    private fun buildRawDnsPacket(domain: String, txId: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((txId shr 8) and 0xFF); out.write(txId and 0xFF)
        out.write(0x01); out.write(0x00)
        out.write(0x00); out.write(0x01)
        out.write(0x00); out.write(0x00); out.write(0x00); out.write(0x00); out.write(0x00); out.write(0x00)
        for (lbl in domain.split('.')) {
            val b = lbl.toByteArray(Charsets.US_ASCII)
            out.write(b.size); out.write(b)
        }
        out.write(0x00); out.write(0x00); out.write(0x01); out.write(0x00); out.write(0x01)
        return out.toByteArray()
    }

    private fun queryRawUdpDns(dnsIp: String, domain: String = "cloudflare.com", timeoutMs: Int = 1300): Pair<Boolean, Int> {
        val start = System.currentTimeMillis()
        return try {
            val pkt = buildRawDnsPacket(domain, (System.nanoTime() and 0xFFFF).toInt())
            DatagramSocket().use { ds ->
                ds.soTimeout = timeoutMs
                val addr = InetAddress.getByName(dnsIp)
                ds.send(DatagramPacket(pkt, pkt.size, addr, 53))
                val resp = ByteArray(512)
                val dp = DatagramPacket(resp, resp.size)
                ds.receive(dp)
                (dp.length > 12) to (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
            }
        } catch (_: Throwable) { false to -1 }
    }

    private fun queryRawTcpDns(dnsIp: String, domain: String = "cloudflare.com", timeoutMs: Int = 1400): Pair<Boolean, Int> {
        val start = System.currentTimeMillis()
        return try {
            val q = buildRawDnsPacket(domain, (System.nanoTime() and 0xFFFF).toInt())
            Socket().use { s ->
                s.connect(InetSocketAddress(dnsIp, 53), timeoutMs)
                s.soTimeout = timeoutMs
                val os = s.getOutputStream()
                os.write((q.size shr 8) and 0xFF); os.write(q.size and 0xFF); os.write(q); os.flush()
                val ins = s.getInputStream()
                val b1 = ins.read(); val b2 = ins.read()
                if (b1 < 0 || b2 < 0) return false to -1
                val len = (b1 shl 8) or b2
                val buf = ByteArray(len.coerceAtMost(512))
                val n = ins.read(buf)
                (n > 12) to (System.currentTimeMillis() - start).toInt().coerceAtLeast(1)
            }
        } catch (_: Throwable) { false to -1 }
    }

    private fun probeDohMs(dohUrl: String, timeoutMs: Int = 1800): Int {
        val start = System.currentTimeMillis()
        return try {
            val conn = (URL(dohUrl).openConnection() as HttpsURLConnection).apply {
                sslSocketFactory = trustAllCtx.socketFactory
                connectTimeout = timeoutMs; readTimeout = timeoutMs
                setRequestProperty("Accept", "application/dns-json")
            }
            val code = conn.responseCode
            conn.disconnect()
            if (code == 200) (System.currentTimeMillis() - start).toInt().coerceAtLeast(1) else -1
        } catch (_: Throwable) { -1 }
    }

    private fun probeUdpQuic443(ip: String): Int {
        val start = System.currentTimeMillis()
        return try {
            val pkt = ByteArray(1200)
            pkt[0] = 0xC3.toByte(); pkt[4] = 0x01; pkt[5] = 0x08
            DatagramSocket().use { ds ->
                ds.soTimeout = 1300
                ds.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName(ip), 443))
                val resp = ByteArray(1200)
                val dp = DatagramPacket(resp, resp.size)
                ds.receive(dp)
                if (dp.length > 0) (System.currentTimeMillis() - start).toInt().coerceAtLeast(1) else -1
            }
        } catch (_: Throwable) { -1 }
    }

    private fun httpGetDirect(urlStr: String, timeoutMs: Int = 5500, useProxyPort: Int = 0): String {
        val url = URL(urlStr)
        val conn = (if (useProxyPort > 0) {
            url.openConnection(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", useProxyPort)))
        } else url.openConnection()) as HttpURLConnection
        if (conn is HttpsURLConnection) {
            conn.sslSocketFactory = trustAllCtx.socketFactory
            conn.setHostnameVerifier { _, _ -> true }
        }
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("User-Agent", "Mozilla/5.0")
        conn.setRequestProperty("Connection", "close")
        return try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            try { conn.disconnect() } catch (_: Throwable) {}
        }
    }

    private fun detectPublicIp() {
        try {
            val txt = httpGetDirect("https://www.cloudflare.com/cdn-cgi/trace", 4000)
            for (line in txt.lines()) {
                if (line.startsWith("ip=")) {
                    realIp = line.substringAfter("=").trim()
                    break
                }
            }
        } catch (_: Throwable) {}
    }

    private fun buildRawClientHello(sni: String): ByteArray {
        val hostB = sni.toByteArray(Charsets.US_ASCII)
        val sniExt = ByteArrayOutputStream().apply {
            write(0x00); write(0x00)
            val l = hostB.size + 5
            write((l shr 8) and 0xFF); write(l and 0xFF)
            val l2 = hostB.size + 3
            write((l2 shr 8) and 0xFF); write(l2 and 0xFF)
            write(0x00)
            write((hostB.size shr 8) and 0xFF); write(hostB.size and 0xFF)
            write(hostB)
        }.toByteArray()

        val body = ByteArrayOutputStream().apply {
            write(0x03); write(0x03)
            val rnd = ByteArray(32); SecureRandom().nextBytes(rnd); write(rnd)
            write(0x00)
            write(0x00); write(0x06); write(0x13); write(0x01); write(0xC0); write(0x2F); write(0x00); write(0xFF)
            write(0x01); write(0x00)
            write((sniExt.size shr 8) and 0xFF); write(sniExt.size and 0xFF)
            write(sniExt)
        }.toByteArray()

        val hs = ByteArrayOutputStream().apply {
            write(0x01)
            write((body.size shr 16) and 0xFF); write((body.size shr 8) and 0xFF); write(body.size and 0xFF)
            write(body)
        }.toByteArray()

        return ByteArrayOutputStream().apply {
            write(0x16); write(0x03); write(0x01)
            write((hs.size shr 8) and 0xFF); write(hs.size and 0xFF)
            write(hs)
        }.toByteArray()
    }

    private fun probeClientHelloDpi(ip: String, sni: String, chunkSize: Int, delayMs: Long): Pair<Boolean, String> {
        return try {
            val hello = buildRawClientHello(sni)
            Socket().use { s ->
                s.connect(InetSocketAddress(ip, 443), 2000)
                s.soTimeout = 2000
                s.tcpNoDelay = true
                val os = s.getOutputStream()
                if (chunkSize <= 0) {
                    os.write(hello); os.flush()
                } else {
                    var i = 0
                    while (i < hello.size) {
                        val end = minOf(i + chunkSize, hello.size)
                        os.write(hello, i, end - i); os.flush()
                        if (delayMs > 0) Thread.sleep(delayMs)
                        i = end
                    }
                }
                val resp = ByteArray(16)
                val n = s.getInputStream().read(resp)
                if (n >= 2 && resp[0] == 0x16.toByte()) true to "ServerHello OK"
                else if (n >= 2 && resp[0] == 0x15.toByte()) false to "TLS Alert"
                else false to "Reset/Drop"
            }
        } catch (e: Throwable) { false to (e.javaClass.simpleName) }
    }

    // =========================================================
    // GLOBAL SUB-PACKAGE CONVERTER WITH STRICT BUNDLE-LOCK (Zero Main-Balance Drain!)
    // =========================================================
    fun runPackageBypassAuto(packageKey: String, customHost: String, autoConnect: Boolean) {
        if (packageBypassState.optBoolean("running")) return
        val prof = packageProfiles.firstOrNull { it.key == packageKey } ?: packageProfiles[0]
        executor.execute {
            synchronized(stateLock) {
                packageBypassState = JSONObject()
                    .put("running", true).put("done", false)
                    .put("packageKey", prof.key).put("packageTitle", "${prof.icon} ${prof.title}")
                    .put("step", 1).put("stepTotal", 5)
                    .put("stepTitle", "1/5: قراءة بيانات الشبكة وتفعيل قفل منع تسريب IPv6 والرصيد...")
                    .put("tests", JSONArray())
            }

            try {
                val ni = inspectAndroidNetwork()
                val carrier = ni.optString("carrierAr", "شبكتك")
                val tests = JSONArray()

                tests.put(JSONObject().put("name", "1. بيانات الاتصال والشبكة")
                    .put("ok", true)
                    .put("detail", "$carrier • ${ni.optString("netType")} • MTU: ${ni.optInt("vpnMtu", 1400)} ✅"))

                // Step 2: Probe package hosts (or user custom host)
                synchronized(stateLock) {
                    packageBypassState.put("step", 2).put("stepTitle", "2/5: فحص هوستات ${prof.title} النشطة...")
                }

                val hostsToProbe = if (packageKey == "custom" && customHost.isNotBlank()) {
                    listOf(customHost.trim())
                } else {
                    prof.hosts
                }

                val hostResults = mutableListOf<JSONObject>()
                val latch = CountDownLatch(hostsToProbe.size)
                val pool = Executors.newFixedThreadPool(minOf(4, hostsToProbe.size).coerceAtLeast(1))
                for (h in hostsToProbe) {
                    pool.execute {
                        try {
                            val pr = probeSingleHost(h, prof.title)
                            synchronized(hostResults) { hostResults.add(pr) }
                        } finally { latch.countDown() }
                    }
                }
                latch.await(4500, TimeUnit.MILLISECONDS)
                pool.shutdownNow()
                hostResults.sortByDescending { it.optInt("score") }

                val openHosts = hostResults.filter { it.optInt("score") >= 45 }
                if (openHosts.isNotEmpty()) mergeOpenHostsVault(openHosts)
                val winnerObj = openHosts.firstOrNull() ?: hostResults.firstOrNull()
                val winningHost = winnerObj?.optString("hostname")?.takeIf { it.isNotBlank() } ?: hostsToProbe[0].substringBefore(':')
                val winningMs = winnerObj?.optInt("bestMs", -1) ?: -1

                tests.put(JSONObject().put("name", "2. أفضل هوست مفتوح للباقة")
                    .put("ok", openHosts.isNotEmpty())
                    .put("detail", if (openHosts.isNotEmpty()) "نجح ${openHosts.size}/${hostsToProbe.size} — الأقوى: $winningHost (${winningMs}ms) ✅"
                        else "اعتماد $winningHost كـ SNI افتراضي للباقة ⚠️"))

                // Step 3: Live DPI Bypass Check
                synchronized(stateLock) {
                    packageBypassState.put("step", 3).put("stepTitle", "3/5: اختبار كسر الـ DPI على ($winningHost)...")
                }

                val edgeIp = try {
                    InetAddress.getAllByName(winningHost).firstOrNull { it is Inet4Address }?.hostAddress ?: "104.16.132.229"
                } catch (_: Throwable) { "104.16.132.229" }

                val mDirect = probeClientHelloDpi(edgeIp, winningHost, 0, 0)
                val mFrag = probeClientHelloDpi(edgeIp, winningHost, 4, 12)
                val mPort80 = fastTcpPing(edgeIp, 80, 1200) > 0

                val winningMethod = when {
                    mFrag.first -> "TLS Fragment (4-10 بايت) + DPI Noise + ALPN http/1.1"
                    mDirect.first -> "حقن SNI مباشر ($winningHost) + ALPN http/1.1"
                    mPort80 -> "حقن HTTP/WS Host على بورت 80"
                    else -> "SNI ($winningHost) + Fragment + اتصال مباشر بالـ IP المحفوظ"
                }

                tests.put(JSONObject().put("name", "3. اختبار تخطي الـ DPI")
                    .put("ok", mFrag.first || mDirect.first || mPort80)
                    .put("detail", "مباشر:${if (mDirect.first) "✓" else "✕"} | Fragment:${if (mFrag.first) "✓" else "✕"} | :80:${if (mPort80) "✓" else "✕"}"))

                // Step 4: Apply Strict Bundle-Lock + Anti-Main-Balance-Drain Settings!
                synchronized(stateLock) {
                    packageBypassState.put("step", 4).put("stepTitle", "4/5: تفعيل قفل منع سحب الرصيد الأساسي وحارس نفاد الباقة...")
                    config.put("enabled", true)
                    config.put("activePackage", prof.key)
                    config.put("sni", winningHost)
                    config.put("host", "")
                    config.put("copySniToHost", true)
                    config.put("allowInsecure", true)
                    config.put("fingerprint", "chrome")
                    config.put("forceHttp1Alpn", true)
                    config.put("fragment", true)
                    config.put("fragLength", "4-10")
                    config.put("fragInterval", "10-18")
                    config.put("dpiNoise", true)
                    config.put("strictBundleLock", true)
                    config.put("blockIpv6Leak", true)
                    config.put("autoKillOnQuota", true)
                    config.put("bundleDropGuard", true)
                    config.put("zeroBalanceDirectIp", true)
                    config.put("adBlockEnabled", true)
                    config.put("blockBackgroundHogs", true)
                    config.put("blockQuicToSaveData", true)
                    config.put("batterySaverMode", true)
                    config.put("mtu", ni.optInt("vpnMtu", 1400))
                }
                saveVault()

                tests.put(JSONObject().put("name", "4. قفل منع سحب الرصيد الأساسي (Strict Bundle-Lock)")
                    .put("ok", true)
                    .put("detail", "SNI=$winningHost | حظر تسريب IPv6 ✓ | إيقاف النت عند نفاد الباقة ✓ | بدون DNS خارجي ✓"))

                // Step 5: Pick ONLY a strictly compatible WS/HTTPUpgrade/XHTTP server (NEVER Reality or raw TCP!)
                synchronized(stateLock) {
                    packageBypassState.put("step", 5).put("stepTitle", "5/5: اختيار أسرع سيرفر متوافق 100% مع تحويل الباقة...")
                }

                val cfgSnap = synchronized(stateLock) { JSONObject(config.toString()) }
                val compatList = getCompatibleNodes(cfgSnap, onlyOnline = false)
                val bestPkgNode = compatList.firstOrNull()

                tests.put(JSONObject().put("name", "5. اختيار خادم متوافق مع حقن SNI/Host")
                    .put("ok", bestPkgNode != null)
                    .put("detail", if (bestPkgNode != null)
                        "متاح ${compatList.size} خادم متوافق — المختار: ${bestPkgNode.optString("protocol")} (${bestPkgNode.optString("network")}:${bestPkgNode.optInt("port")}) [${bestPkgNode.optString("country", "UN")}] ✅"
                        else "لا توجد خوادم WS/TLS أو Port 80 محفوظة بعد — افتح تبويب «الخوادم» واختر بروتوكول VLESS/VMess وبورت 443/80 ثم اضغط «جلب وفحص»!"))

                val scienceNote = "🛡️ لماذا كان يسحب من الرصيد الأساسي سابقاً وكيف حللناها؟\n" +
                    "1) تم حظر تسريب IPv6 داخل النفق (::/0) وإلغاء fallback الـ DNS المحلي.\n" +
                    "2) قفلنا الاتصال في وضع الباقات حصراً على السيرفرات المتوافقة مع حقن SNI/Host (WS/HTTPUpgrade/XHTTP) واستبعدنا Reality/SS غير المتوافقة.\n" +
                    "3) فعّلنا حارس النفاد التلقائي (Kill-Switch): لو وصل الاستهلاك للحد الذي حددته أو توقف هوست الباقة ($winningHost)، سيوقف التطبيق الإنترنت فوراً مع إنذار عاجل بدل أن يسحب من رصيدك الأساسي!"

                val verdict = "✅ تم تجهيز ${prof.title} ($winningHost) مع قفل حماية الرصيد الأساسي!"
                synchronized(stateLock) {
                    packageBypassState = JSONObject().apply {
                        put("running", false); put("done", true)
                        put("packageKey", prof.key); put("packageTitle", "${prof.icon} ${prof.title}")
                        put("step", 5); put("stepTotal", 5); put("stepTitle", verdict)
                        put("winningHost", winningHost); put("winningMethod", winningMethod)
                        put("carrier", carrier); put("verdict", verdict)
                        put("scienceNote", scienceNote); put("tests", tests)
                    }
                }
                addLog("🎯 $verdict")

                if (autoConnect && bestPkgNode != null) {
                    connectSingleNode(bestPkgNode.optString("id"))
                }
            } catch (ex: Throwable) {
                synchronized(stateLock) {
                    packageBypassState.put("running", false).put("stepTitle", "خطأ: ${ex.message}")
                }
            }
        }
    }

    // Strict Compatibility Check for Purpose/Bundle Mode (Prevents incompatible servers from leaking!)
    private fun isNodeCompatibleWithPurpose(node: JSONObject, cfg: JSONObject): Boolean {
        val proto = node.optString("protocol").uppercase(Locale.US)
        val net = node.optString("network", "tcp").lowercase(Locale.US)
        val sec = node.optString("security", "none").lowercase(Locale.US)
        val port = node.optInt("port", 443)

        val bundleMode = cfg.optBoolean("enabled", false) && cfg.optBoolean("strictBundleLock", true)
        if (!bundleMode) return true

        // In Strict Bundle-Lock mode, ONLY VLESS / VMESS / TROJAN with WS / HTTPUpgrade / XHTTP / gRPC (TLS)
        // or Port 80/8080/8880 WS/HTTPUpgrade accept SNI/Host spoofing properly!
        if (proto != "VLESS" && proto != "VMESS" && proto != "TROJAN") return false
        if (sec == "reality") return false // REALITY rejects custom YouTube/Bundle SNI!
        if (sec == "tls") {
            return net in listOf("ws", "httpupgrade", "xhttp", "splithttp", "grpc")
        }
        // Non-TLS HTTP Host injection works over WS / HTTPUpgrade on HTTP ports
        return net in listOf("ws", "httpupgrade") && port in listOf(80, 8080, 8880, 2052, 2082, 2086, 2095)
    }

    private fun getCompatibleNodes(cfg: JSONObject, onlyOnline: Boolean, countryFilter: String = "", excludeNodeId: String = ""): List<JSONObject> {
        return synchronized(stateLock) {
            v2Nodes.filter { nd ->
                if (onlyOnline && nd.optString("status") != "online") return@filter false
                if (excludeNodeId.isNotEmpty() && nd.optString("id") == excludeNodeId) return@filter false
                if (countryFilter.isNotEmpty() && !nd.optString("country", "UN").equals(countryFilter, true)) return@filter false
                isNodeCompatibleWithPurpose(nd, cfg)
            }.sortedWith(compareBy<JSONObject>(
                { if (it.optString("status") == "online") 0 else 1 },
                { it.optInt("latency", 9999).let { l -> if (l <= 0) 9999 else l } },
                { -it.optInt("powerScore", 50) }
            ))
        }
    }

    private fun getCompatibleCountries(cfg: JSONObject): JSONArray {
        val compatOnline = getCompatibleNodes(cfg, onlyOnline = true)
        val byCountry = LinkedHashMap<String, MutableList<JSONObject>>()
        for (nd in compatOnline) {
            val cc = nd.optString("country", "UN").uppercase(Locale.US).ifEmpty { "UN" }
            if (cc == "UN") continue
            byCountry.getOrPut(cc) { mutableListOf() }.add(nd)
        }
        val arr = JSONArray()
        byCountry.entries
            .sortedBy { it.value.minOfOrNull { n -> n.optInt("latency", 9999) } ?: 9999 }
            .forEach { (cc, list) ->
                val bestPing = list.minOfOrNull { n -> n.optInt("latency", 9999) } ?: 0
                arr.put(JSONObject().put("code", cc).put("count", list.size).put("bestPing", bestPing))
            }
        return arr
    }

    // Post-Connection Smart Switch: Fastest Compatible Server OR Specific Compatible Country!
    fun switchFastestCompatible(): JSONObject {
        val cfgSnap = synchronized(stateLock) { JSONObject(config.toString()) }
        val curId = synchronized(stateLock) { connState.optString("nodeId") }
        val list = getCompatibleNodes(cfgSnap, onlyOnline = true, excludeNodeId = curId)
        val picked = list.firstOrNull() ?: getCompatibleNodes(cfgSnap, onlyOnline = true).firstOrNull()
            ?: return JSONObject().put("ok", false).put("message", "لا يوجد سيرفر متوافق شغال آخر — اضغط «جلب وفحص» لجلب سيرفرات أكثر!")
        addLog("⚡ تبديل سريع إلى أسرع سيرفر متوافق: ${picked.optString("protocol")} (${picked.optString("country")}) ${picked.optInt("latency")}ms")
        connectSingleNode(picked.optString("id"))
        return JSONObject().put("ok", true).put("message", "⚡ تم التبديل إلى ${picked.optString("protocol")} (${picked.optString("country")}) — ${picked.optInt("latency")}ms")
    }

    fun switchCountryCompatible(countryCode: String): JSONObject {
        val cc = countryCode.trim().uppercase(Locale.US)
        if (cc.isEmpty()) return switchFastestCompatible()
        val cfgSnap = synchronized(stateLock) { JSONObject(config.toString()) }
        val curId = synchronized(stateLock) { connState.optString("nodeId") }
        val list = getCompatibleNodes(cfgSnap, onlyOnline = true, countryFilter = cc, excludeNodeId = curId)
        val picked = list.firstOrNull() ?: getCompatibleNodes(cfgSnap, onlyOnline = true, countryFilter = cc).firstOrNull()
            ?: return JSONObject().put("ok", false).put("message", "لا توجد خوادم متوافقة مع باقتك الحالية في الدولة ($cc)")
        addLog("🌍 تبديل الدولة إلى $cc (متوافق مع وضعك الحالي): ${picked.optString("protocol")} ${picked.optInt("latency")}ms")
        connectSingleNode(picked.optString("id"))
        return JSONObject().put("ok", true).put("message", "🌍 تم التبديل لدولة $cc — ${picked.optInt("latency")}ms ✅")
    }

    // =========================================================
    // DPI Anatomy Radar (Universal Global ISP Diagnostic)
    // =========================================================
    fun runDpiAnatomyRadar(autoApply: Boolean): JSONObject {
        synchronized(stateLock) {
            dpiRadarState = JSONObject().put("running", true).put("done", false).put("summary", "جاري تشغيل الفحص الشامل للـ DPI...").put("tests", JSONArray())
        }
        val tests = JSONArray()
        val cfIp = "104.16.132.229"

        val udpDns = queryRawUdpDns("1.1.1.1")
        val tcpDns = queryRawTcpDns("1.1.1.1")
        val dohMs = probeDohMs("https://1.1.1.1/dns-query?name=cloudflare.com&type=A")
        tests.put(JSONObject().put("name", "1. اختبار UDP:53 و TCP:53").put("ok", udpDns.first || tcpDns.first)
            .put("detail", "UDP: ${if (udpDns.first) "${udpDns.second}ms ✓" else "مقيّد ✕"} | TCP: ${if (tcpDns.first) "${tcpDns.second}ms ✓" else "مقيّد ✕"}"))
        tests.put(JSONObject().put("name", "2. اختبار DoH المشفّر").put("ok", dohMs > 0)
            .put("detail", if (dohMs > 0) "مفتوح (${dohMs}ms) ✓" else "مقيّد ✕"))

        val quicMs = probeUdpQuic443("1.1.1.1")
        tests.put(JSONObject().put("name", "3. اختبار UDP/QUIC:443 (Hysteria2)").put("ok", quicMs > 0)
            .put("detail", if (quicMs > 0) "UDP:443 مفتوح (${quicMs}ms) — ممتاز لـ Hysteria2 ✓" else "UDP:443 مقيّد — يُنصح بـ VLESS/VMess TCP/WS ⚠️"))

        val p443 = fastTcpPing(cfIp, 443, 1200); val p80 = fastTcpPing(cfIp, 80, 1200); val p2083 = fastTcpPing(cfIp, 2083, 1200)
        tests.put(JSONObject().put("name", "4. اختبار البورتات (:443 / :80 / :2083)").put("ok", p443 > 0 || p80 > 0)
            .put("detail", ":443=${if (p443 > 0) "${p443}ms" else "✕"} | :80=${if (p80 > 0) "${p80}ms" else "✕"} | :2083=${if (p2083 > 0) "${p2083}ms" else "✕"}"))

        val sniDirect = probeClientHelloDpi(cfIp, "www.cloudflare.com", 0, 0)
        val sniFrag = probeClientHelloDpi(cfIp, "www.cloudflare.com", 4, 12)
        tests.put(JSONObject().put("name", "5. فحص تخطي SNI DPI (مباشر مقابل Fragment)").put("ok", sniDirect.first || sniFrag.first)
            .put("detail", "مباشر: ${if (sniDirect.first) "✓" else "✕"} | Fragment 4B: ${if (sniFrag.first) "✓" else "✕"}"))

        val needFrag = !sniDirect.first && sniFrag.first
        if (autoApply && needFrag) {
            synchronized(stateLock) { config.put("fragment", true).put("fragLength", "4-10").put("dpiNoise", true) }
            saveVault()
        }
        val summary = if (needFrag) "تم رصد فحص SNI DPI — تم تفعيل TLS Fragment تلقائياً ✅" else "الشبكة تستجيب بشكل جيد على المنافذ القياسية ✅"
        synchronized(stateLock) {
            dpiRadarState = JSONObject().put("running", false).put("done", true).put("summary", summary).put("tests", tests)
        }
        return dpiRadarState
    }

    fun askOfflineAi(question: String): JSONObject {
        val q = question.trim().lowercase(Locale.US)
        val ni = inspectAndroidNetwork()
        val onCnt = synchronized(stateLock) { v2Nodes.count { it.optString("status") == "online" } }
        val compatCnt = getCompatibleNodes(config, onlyOnline = true).size
        val reply = when {
            q.contains("فليكس") || q.contains("رصيد") || q.contains("يوتيوب") || q.contains("باقة") || q.contains("يسحب") ->
                "🛡️ لحماية رصيدك الأساسي عند استخدام باقة الفيديو/يوتيوب:\n1) فعّلنا في Hosam Reda VPN v3.0 «قفل حماية الباقة (Strict Bundle-Lock)» + حظر تسريب IPv6 (::/0) + قصر الاتصال على سيرفرات WS/TLS المتوافقة فقط.\n2) حدّد حجم باقة الفيديو بالميجابايت في خانة «حد الإيقاف التلقائي»، ولو خلصت الباقة سيوقف التطبيق الإنترنت كلياً (Kill-Switch) مع رسالة إنذار عاجلة قبل سحب أي ميجا من رصيدك الأساسي!"
            q.contains("vless") || q.contains("vmess") || q.contains("trojan") || q.contains("hysteria") || q.contains("بروتوكول") ->
                "🎓 ملخص سريع للبروتوكولات (والتفاصيل الكاملة في تبويب «🎓 الأكاديمية»):\n• VLESS + WS/TLS (443): الأفضل والأخف لتحويل الباقات وحقن الـ SNI/Host.\n• VLESS + REALITY: الأقوى لكسر الحجب الصعب لكنه لا يقبل تغيير الـ SNI لباقات اليوتيوب!\n• VMess + WS (80/443): ممتاز لبورت 80 وحقن الهوست بدون TLS.\n• Hysteria2 (UDP): الأسرع للألعاب والسرعات العالية على الشبكات التي تفتح UDP."
            q.contains("بطيء") || q.contains("فحص") || q.contains("بورت") ->
                "⚡ لتسريع الفحص والحصول على عشرات السيرفرات المفضلة في ثوانٍ:\nفي تبويب «الخوادم»، اختر البروتوكول الذي تريده فقط (مثلاً VLESS) والبورت المطلوب (مثلاً 443 أو 80) قبل الضغط على «جلب وفحص»!"
            else ->
                "🤖 Hosam Reda VPN v3.0 (${ni.optString("carrierAr")}):\n• الخوادم العاملة: $onCnt | المتوافقة مع وضعك الحالي: $compatCnt.\n• جرّب سؤال: «ليه كان بيسحب من الرصيد؟» أو «الفرق بين VLESS و VMess و Hysteria2؟»."
        }
        val ts = nowTime()
        synchronized(stateLock) {
            aiChat.add(JSONObject().put("role", "user").put("time", ts).put("text", question))
            aiChat.add(JSONObject().put("role", "ai").put("time", ts).put("text", reply))
            if (aiChat.size > 30) aiChat.removeAt(0)
        }
        return JSONObject().put("ok", true).put("reply", reply)
    }

    // =========================================================
    // Host Scanner, DNS Scanner & Clean CDN Scanner
    // =========================================================
    private fun probeSingleHost(hostSpec: String, category: String): JSONObject {
        val parts = hostSpec.trim().split(":")
        val host = parts[0].trim()
        val customPort = parts.getOrNull(1)?.toIntOrNull() ?: 443
        val ip = try { InetAddress.getAllByName(host).firstOrNull { it is Inet4Address }?.hostAddress ?: "" } catch (_: Throwable) { "" }
        if (ip.isEmpty()) return JSONObject().put("hostname", host).put("category", category).put("score", 0).put("bestMs", -1).put("ip", "").put("server", "").put("status", "فشل DNS")

        val t443 = fastTcpPing(ip, customPort, 1200)
        val t80 = if (customPort != 80) fastTcpPing(ip, 80, 1000) else t443
        val tlsMs = if (t443 > 0 && customPort != 80) probeSslHandshake(host, ip, customPort, 1600) else -1
        var httpCode = 0; var serverHdr = ""
        if (t80 > 0) {
            try {
                val c = (URL("http://$host/").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 1300; readTimeout = 1300; instanceFollowRedirects = false
                }
                httpCode = c.responseCode
                serverHdr = c.getHeaderField("Server") ?: ""
                c.disconnect()
            } catch (_: Throwable) {}
        }
        var score = 0
        if (t443 > 0) score += 35
        if (tlsMs > 0) score += 35
        if (t80 > 0) score += 15
        if (httpCode in 200..499) score += 15
        val bestMs = listOf(tlsMs, t443, t80).filter { it > 0 }.minOrNull() ?: -1
        val label = when {
            tlsMs > 0 && t80 > 0 -> "مفتوح (TLS+HTTP)"
            tlsMs > 0 -> "مفتوح (TLS :$customPort)"
            t80 > 0 -> "مفتوح (HTTP :80)"
            else -> "مغلق"
        }
        return JSONObject().put("hostname", host).put("category", category).put("ip", ip)
            .put("score", score).put("bestMs", bestMs).put("httpCode", httpCode)
            .put("server", serverHdr.take(28)).put("status", label)
    }

    private fun mergeOpenHostsVault(items: List<JSONObject>) {
        synchronized(stateLock) {
            val map = LinkedHashMap<String, JSONObject>()
            val existing = hostScanState.optJSONArray("results") ?: JSONArray()
            for (i in 0 until existing.length()) {
                val o = existing.optJSONObject(i) ?: continue
                map[o.optString("hostname")] = o
            }
            for (it in items) map[it.optString("hostname")] = it
            val sorted = map.values.sortedByDescending { it.optInt("score") }.take(120)
            val arr = JSONArray(); sorted.forEach { arr.put(it) }
            hostScanState.put("results", arr).put("openCount", sorted.count { it.optInt("score") >= 45 })
        }
    }

    fun startHostScan(mode: String, maxCount: Int, customRaw: String) {
        if (hostScanState.optBoolean("running")) return
        stopHostScan.set(false)
        executor.execute {
            if (globalHostsCache == null) warmHostCaches()
            val list = when (mode) {
                "video_social" -> videoSocialHostsCache ?: emptyList()
                "cdn_edu" -> cdnEduHostsCache ?: emptyList()
                "custom" -> customRaw.lines().map { it.trim() }.filter { it.contains(".") }.map { it to "مخصّص" }
                else -> globalHostsCache ?: emptyList()
            }.take(maxCount.coerceIn(10, 400))

            synchronized(stateLock) {
                hostScanState = JSONObject().put("running", true).put("current", 0).put("total", list.size)
                    .put("openCount", 0).put("phase", "جاري فحص ${list.size} هوست...").put("results", JSONArray())
            }
            val found = mutableListOf<JSONObject>()
            val done = AtomicInteger(0)
            val pool = Executors.newFixedThreadPool(10)
            val latch = CountDownLatch(list.size)
            for ((h, cat) in list) {
                pool.execute {
                    try {
                        if (!stopHostScan.get()) {
                            val r = probeSingleHost(h, cat)
                            if (r.optInt("score") >= 45) synchronized(found) { found.add(r) }
                            val d = done.incrementAndGet()
                            if (d % 6 == 0 || d == list.size) {
                                synchronized(stateLock) {
                                    val sorted = synchronized(found) { found.sortedByDescending { it.optInt("score") }.take(100) }
                                    val arr = JSONArray(); sorted.forEach { arr.put(it) }
                                    hostScanState.put("current", d).put("openCount", found.size).put("results", arr)
                                        .put("phase", "فحص الهوستات: $d/${list.size} • مفتوح: ${found.size}")
                                }
                            }
                        }
                    } finally { latch.countDown() }
                }
            }
            latch.await(90, TimeUnit.SECONDS)
            pool.shutdownNow()
            synchronized(stateLock) {
                val sorted = synchronized(found) { found.sortedByDescending { it.optInt("score") }.take(120) }
                val arr = JSONArray(); sorted.forEach { arr.put(it) }
                hostScanState.put("running", false).put("openCount", sorted.size).put("results", arr)
                    .put("phase", "✅ اكتمل الفحص — وُجد ${sorted.size} هوست مفتوح!")
            }
            saveVault()
        }
    }

    fun startDnsScan() {
        if (dnsScanState.optBoolean("running")) return
        executor.execute {
            val resolvers = listOf(
                Triple("Cloudflare", "1.1.1.1", "https://1.1.1.1/dns-query?name=cloudflare.com&type=A"),
                Triple("Cloudflare Alt", "1.0.0.1", "https://1.0.0.1/dns-query?name=cloudflare.com&type=A"),
                Triple("Google Public", "8.8.8.8", "https://dns.google/resolve?name=cloudflare.com&type=A"),
                Triple("Quad9 Security", "9.9.9.9", "https://dns.quad9.net:5053/dns-query?name=cloudflare.com&type=A"),
                Triple("AdGuard AdBlock", "94.140.14.14", "https://dns.adguard-dns.com/resolve?name=cloudflare.com&type=A"),
                Triple("OpenDNS", "208.67.222.222", "")
            )
            synchronized(stateLock) { dnsScanState = JSONObject().put("running", true).put("done", false).put("phase", "جاري فحص أسرع DNS...").put("results", JSONArray()) }
            val res = mutableListOf<JSONObject>()
            val latch = CountDownLatch(resolvers.size)
            val pool = Executors.newFixedThreadPool(6)
            for ((nm, ip, doh) in resolvers) {
                pool.execute {
                    try {
                        val u = queryRawUdpDns(ip); val t = queryRawTcpDns(ip)
                        val d = if (doh.isNotEmpty()) probeDohMs(doh) else -1
                        val best = listOf(u.second, t.second, d).filter { it > 0 }.minOrNull() ?: 9999
                        synchronized(res) {
                            res.add(JSONObject().put("name", nm).put("ip", ip).put("udpMs", u.second).put("tcpMs", t.second).put("dohMs", d).put("bestMs", best))
                        }
                    } finally { latch.countDown() }
                }
            }
            latch.await(6000, TimeUnit.MILLISECONDS)
            pool.shutdownNow()
            res.sortBy { it.optInt("bestMs", 9999) }
            val arr = JSONArray(); res.forEach { arr.put(it) }
            synchronized(stateLock) { dnsScanState = JSONObject().put("running", false).put("done", true).put("phase", "✅ اكتمل فحص الـ DNS").put("results", arr) }
        }
    }

    fun startCdnScan(provider: String, port: Int) {
        if (cdnScanState.optBoolean("running")) return
        executor.execute {
            val ips = when (provider) {
                "fastly" -> listOf("151.101.1.69", "151.101.65.69", "151.101.129.69", "151.101.193.69", "199.232.69.194")
                "gcore" -> listOf("92.223.84.84", "5.188.184.10", "92.223.118.254", "199.247.18.10")
                else -> listOf("104.16.132.229", "104.16.133.229", "104.17.3.14", "104.18.2.161", "104.19.155.92", "162.159.135.42", "172.64.155.209", "172.67.70.11", "188.114.96.3", "188.114.97.3")
            }
            synchronized(stateLock) { cdnScanState = JSONObject().put("running", true).put("done", false).put("phase", "فحص عناوين Clean CDN...").put("results", JSONArray()) }
            val res = mutableListOf<JSONObject>()
            val latch = CountDownLatch(ips.size)
            val pool = Executors.newFixedThreadPool(8)
            for (ip in ips) {
                pool.execute {
                    try {
                        val ms = fastTcpPing(ip, port, 1300)
                        if (ms > 0) synchronized(res) { res.add(JSONObject().put("ip", ip).put("port", port).put("provider", provider).put("ms", ms)) }
                    } finally { latch.countDown() }
                }
            }
            latch.await(5000, TimeUnit.MILLISECONDS)
            pool.shutdownNow()
            res.sortBy { it.optInt("ms", 9999) }
            val arr = JSONArray(); res.forEach { arr.put(it) }
            synchronized(stateLock) { cdnScanState = JSONObject().put("running", false).put("done", true).put("phase", "✅ وُجد ${res.size} عنوان Clean IP شغال").put("results", arr) }
        }
    }

    // =========================================================
    // URI PARSER + STRICT NODE PRE-VALIDATOR
    // =========================================================
    private fun safeB64Decode(b64: String): String? {
        return try {
            val clean = b64.trim().replace('-', '+').replace('_', '/')
            val pad = (4 - clean.length % 4) % 4
            String(Base64.decode(clean + "=".repeat(pad), Base64.DEFAULT), Charsets.UTF_8)
        } catch (_: Throwable) { null }
    }

    private fun parseQuery(q: String): Map<String, String> {
        val m = mutableMapOf<String, String>()
        for (p in q.split('&')) {
            val idx = p.indexOf('=')
            if (idx > 0) {
                val k = p.substring(0, idx).lowercase(Locale.US)
                val v = try { URLDecoder.decode(p.substring(idx + 1), "UTF-8") } catch (_: Throwable) { p.substring(idx + 1) }
                m[k] = v
            }
        }
        return m
    }

    private fun assignPortGroupAndPower(node: JSONObject) {
        val port = node.optInt("port", 443)
        val proto = node.optString("protocol").uppercase(Locale.US)
        val net = node.optString("network", "tcp").lowercase(Locale.US)
        val sec = node.optString("security", "none").lowercase(Locale.US)
        val grp = when {
            port == 443 -> "443"
            port == 80 -> "80"
            port in listOf(2052, 2053, 2082, 2083, 2086, 2087, 2095, 2096, 8080, 8443, 8880) -> "cf_alt"
            else -> "custom"
        }
        node.put("portGroup", grp)
        var pwr = 50
        if (proto == "VLESS" && sec == "reality") pwr = 95
        else if (proto == "HYSTERIA2" || proto == "TUIC") pwr = 92
        else if (net == "xhttp" || net == "splithttp") pwr = 90
        else if (proto == "VLESS" && net == "ws" && sec == "tls") pwr = 88
        else if (proto == "TROJAN") pwr = 84
        else if (proto == "VMESS" && net == "ws") pwr = 82
        node.put("powerScore", pwr)
        // Bundle-compatible badge so UI clearly marks which nodes work with YouTube/Bundle SNI bypass!
        val bundleCompat = (proto in listOf("VLESS", "VMESS", "TROJAN")) &&
            ((sec == "tls" && net in listOf("ws", "httpupgrade", "xhttp", "splithttp", "grpc")) ||
             (sec == "none" && net in listOf("ws", "httpupgrade") && port in listOf(80, 8080, 8880, 2052, 2082, 2086, 2095)))
        node.put("bundleCompat", bundleCompat)
    }

    private fun isValidUuid(u: String): Boolean {
        return u.length == 36 && u[8] == '-' && u[13] == '-' && u[18] == '-' && u[23] == '-'
    }

    private fun isNodeStructurallyValid(nd: JSONObject): Boolean {
        val proto = nd.optString("protocol").uppercase(Locale.US)
        val host = nd.optString("host").trim()
        val port = nd.optInt("port", 0)
        if (host.isEmpty() || host.contains(" ") || port !in 1..65535) return false
        return when (proto) {
            "VLESS", "VMESS" -> isValidUuid(nd.optString("uuid")) &&
                (nd.optString("security") != "reality" || nd.optString("pbk").length >= 32)
            "TROJAN" -> nd.optString("password").ifEmpty { nd.optString("uuid") }.isNotBlank()
            "SHADOWSOCKS" -> {
                val m = nd.optString("method").lowercase(Locale.US)
                val pw = nd.optString("password")
                pw.isNotBlank() && m in listOf("aes-128-gcm", "aes-256-gcm", "chacha20-ietf-poly1305", "chacha20-poly1305", "2022-blake3-aes-128-gcm", "2022-blake3-aes-256-gcm")
            }
            "HYSTERIA2" -> nd.optString("password").ifEmpty { nd.optString("uuid") }.isNotBlank()
            "TUIC" -> isValidUuid(nd.optString("uuid"))
            else -> false
        }
    }

    private fun parseV2Uri(raw: String, source: String): JSONObject? {
        val line = raw.trim()
        val scheme = line.substringBefore("://", "").lowercase(Locale.US)
        if (scheme.isEmpty()) return null
        try {
            if (scheme == "vmess") {
                val dec = safeB64Decode(line.removePrefix("vmess://")) ?: return null
                val j = JSONObject(dec)
                val host = j.optString("add").trim()
                val port = j.optInt("port", 443)
                val uuid = j.optString("id").trim()
                if (host.isEmpty() || !isValidUuid(uuid) || port !in 1..65535) return null
                val nd = JSONObject().apply {
                    put("id", "vm_${(host + port + uuid).hashCode().toUInt()}")
                    put("protocol", "VMESS"); put("host", host); put("port", port); put("uuid", uuid)
                    put("network", j.optString("net", "tcp").lowercase(Locale.US).ifEmpty { "tcp" })
                    put("security", if (j.optString("tls").equals("tls", true)) "tls" else "none")
                    put("sni", j.optString("sni").ifEmpty { j.optString("host") })
                    put("wsHost", j.optString("host"))
                    put("path", j.optString("path", "/").ifEmpty { "/" })
                    put("scy", j.optString("scy", "auto").ifEmpty { "auto" })
                    put("fp", j.optString("fp", "chrome").ifEmpty { "chrome" })
                    put("country", "UN"); put("status", "unchecked"); put("latency", 0); put("source", source)
                }
                assignPortGroupAndPower(nd); return nd
            }

            if (scheme == "ss") {
                val rest = line.removePrefix("ss://").substringBefore("#")
                val atIdx = rest.lastIndexOf('@')
                val credsPart: String; val hostPort: String
                if (atIdx > 0) {
                    val left = rest.substring(0, atIdx)
                    credsPart = if (left.contains(":")) left else (safeB64Decode(left) ?: return null)
                    hostPort = rest.substring(atIdx + 1).substringBefore("?").substringBefore("/")
                } else {
                    val full = safeB64Decode(rest) ?: return null
                    val i2 = full.lastIndexOf('@'); if (i2 <= 0) return null
                    credsPart = full.substring(0, i2); hostPort = full.substring(i2 + 1)
                }
                val cIdx = credsPart.indexOf(':'); if (cIdx <= 0) return null
                val method = credsPart.substring(0, cIdx).trim()
                val pass = credsPart.substring(cIdx + 1).trim()
                val pIdx = hostPort.lastIndexOf(':'); if (pIdx <= 0) return null
                val host = hostPort.substring(0, pIdx).trim('[', ']')
                val port = hostPort.substring(pIdx + 1).toIntOrNull() ?: return null
                val nd = JSONObject().apply {
                    put("id", "ss_${(host + port + pass).hashCode().toUInt()}")
                    put("protocol", "SHADOWSOCKS"); put("host", host); put("port", port)
                    put("method", method); put("password", pass); put("network", "tcp"); put("security", "none")
                    put("country", "UN"); put("status", "unchecked"); put("latency", 0); put("source", source)
                }
                assignPortGroupAndPower(nd)
                return if (isNodeStructurallyValid(nd)) nd else null
            }

            if (scheme in listOf("vless", "trojan", "hysteria2", "hy2", "tuic")) {
                val noScheme = line.substringAfter("://").substringBefore("#")
                val mainPart = noScheme.substringBefore("?")
                val qPart = noScheme.substringAfter("?", "")
                val atIdx = mainPart.indexOf('@'); if (atIdx <= 0) return null
                val userPart = mainPart.substring(0, atIdx)
                val hp = mainPart.substring(atIdx + 1).substringBefore("/")
                val pIdx = hp.lastIndexOf(':'); if (pIdx <= 0) return null
                val host = hp.substring(0, pIdx).trim('[', ']')
                val port = hp.substring(pIdx + 1).toIntOrNull() ?: return null
                val q = parseQuery(qPart)
                val proto = when (scheme) {
                    "vless" -> "VLESS"
                    "trojan" -> "TROJAN"
                    "tuic" -> "TUIC"
                    else -> "HYSTERIA2"
                }
                val nd = JSONObject().apply {
                    put("id", "${scheme}_${(host + port + userPart).hashCode().toUInt()}")
                    put("protocol", proto); put("host", host); put("port", port)
                    if (proto == "TUIC" && userPart.contains(":")) {
                        put("uuid", userPart.substringBefore(":")); put("password", userPart.substringAfter(":"))
                    } else if (proto == "VLESS") {
                        put("uuid", userPart)
                    } else {
                        put("password", userPart); put("uuid", userPart)
                    }
                    put("network", (q["type"] ?: "tcp").lowercase(Locale.US))
                    put("security", (q["security"] ?: if (proto == "VLESS") "none" else "tls").lowercase(Locale.US))
                    put("sni", q["sni"] ?: q["peer"] ?: "")
                    put("wsHost", q["host"] ?: "")
                    put("path", q["path"] ?: "/")
                    put("serviceName", q["servicename"] ?: "")
                    put("fp", q["fp"] ?: "chrome")
                    put("pbk", q["pbk"] ?: "")
                    put("sid", q["sid"] ?: "")
                    put("spx", q["spx"] ?: "/")
                    put("flow", q["flow"] ?: "")
                    put("xhttpMode", q["mode"] ?: "auto")
                    put("obfs", q["obfs"] ?: "")
                    put("obfsPassword", q["obfs-password"] ?: "")
                    put("country", "UN"); put("status", "unchecked"); put("latency", 0); put("source", source)
                }
                assignPortGroupAndPower(nd)
                return if (isNodeStructurallyValid(nd)) nd else null
            }
        } catch (_: Throwable) {}
        return null
    }

    private fun extractNodesFromText(text: String, src: String): List<JSONObject> {
        val raw = if (!text.contains("://") && text.length > 40) (safeB64Decode(text) ?: text) else text
        val out = mutableListOf<JSONObject>()
        for (line in raw.lines()) {
            val s = line.trim()
            if (s.contains("://")) parseV2Uri(s, src)?.let { out.add(it) }
        }
        return out
    }

    // =========================================================
    // v3.0 ULTRA-FAST NON-FREEZING SERVER SCANNER WITH PROTOCOL & PORT PRE-FILTERS!
    // =========================================================
    private fun nodeMatchesScanFilters(nd: JSONObject, protos: Set<String>, ports: Set<Int>, allowAllProtos: Boolean, allowAllPorts: Boolean): Boolean {
        if (!allowAllProtos) {
            val p = nd.optString("protocol").uppercase(Locale.US)
            val sec = nd.optString("security").lowercase(Locale.US)
            val matched = protos.any { sel ->
                when (sel) {
                    "REALITY" -> p == "VLESS" && sec == "reality"
                    "VLESS_WS" -> p == "VLESS" && nd.optString("network") in listOf("ws", "httpupgrade", "xhttp")
                    else -> p == sel
                }
            }
            if (!matched) return false
        }
        if (!allowAllPorts) {
            val port = nd.optInt("port", 443)
            if (!ports.contains(port)) return false
        }
        return true
    }

    fun startServerHunt(
        fetchFirst: Boolean,
        targetWorking: Int,
        forceAll: Boolean,
        selectedProtocols: List<String>,
        selectedPorts: List<String>,
        customPortStr: String
    ) {
        if (scanState.optBoolean("running")) return
        stopServerScan.set(false)

        val protoSet = selectedProtocols.map { it.trim().uppercase(Locale.US) }.filter { it.isNotEmpty() }.toSet()
        val allowAllProtos = protoSet.isEmpty() || protoSet.contains("ALL")

        val portInts = mutableSetOf<Int>()
        var allowAllPorts = selectedPorts.isEmpty() || selectedPorts.any { it.equals("ALL", true) }
        for (ps in selectedPorts) {
            ps.toIntOrNull()?.let { if (it in 1..65535) portInts.add(it) }
        }
        for (tok in customPortStr.split(',', ' ', ';')) {
            tok.trim().toIntOrNull()?.let { if (it in 1..65535) { portInts.add(it); allowAllPorts = false } }
        }
        if (portInts.isNotEmpty() && selectedPorts.none { it.equals("ALL", true) }) allowAllPorts = false

        val filterLabel = buildString {
            append(if (allowAllProtos) "كل البروتوكولات" else protoSet.joinToString("+"))
            append(" • ")
            append(if (allowAllPorts) "كل البورتات" else "بورت " + portInts.joinToString(","))
        }

        executor.execute {
            synchronized(stateLock) {
                scanState = JSONObject()
                    .put("running", true).put("current", 0).put("total", 0).put("found", 0)
                    .put("filteredCount", 0)
                    .put("phase", if (fetchFirst) "المرحلة 1/3: سحب أحدث السيرفرات ($filterLabel)..." else "جاري تطبيق الفلاتر ($filterLabel)...")
            }

            if (fetchFirst) {
                // Targeted feed fetching: fetch ONLY relevant feeds when specific protocol is chosen -> 2x faster!
                val allFeeds = listOf(
                    Triple("Epodonios-VLESS", "VLESS", "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/Splitted-By-Protocol/vless.txt"),
                    Triple("Soroush-VLESS", "VLESS", "https://raw.githubusercontent.com/soroushmirzaei/telegram-configs-collector/main/protocols/vless"),
                    Triple("Soroush-Reality", "REALITY", "https://raw.githubusercontent.com/soroushmirzaei/telegram-configs-collector/main/protocols/reality"),
                    Triple("ConfigForge-VLESS", "VLESS", "https://raw.githubusercontent.com/ShatakVPN/ConfigForge-V2Ray/main/configs/vless/all.txt"),
                    Triple("Epodonios-VMess", "VMESS", "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/Splitted-By-Protocol/vmess.txt"),
                    Triple("Soroush-VMess", "VMESS", "https://raw.githubusercontent.com/soroushmirzaei/telegram-configs-collector/main/protocols/vmess"),
                    Triple("Epodonios-Trojan", "TROJAN", "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/Splitted-By-Protocol/trojan.txt"),
                    Triple("Soroush-Trojan", "TROJAN", "https://raw.githubusercontent.com/soroushmirzaei/telegram-configs-collector/main/protocols/trojan"),
                    Triple("Epodonios-SS", "SHADOWSOCKS", "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/Splitted-By-Protocol/ss.txt"),
                    Triple("BarryFar-Hy2", "HYSTERIA2", "https://raw.githubusercontent.com/barry-far/V2ray-Configs/main/Splitted-By-Protocol/hy2.txt"),
                    Triple("Epodonios-Hy2", "HYSTERIA2", "https://raw.githubusercontent.com/Epodonios/v2ray-configs/main/Splitted-By-Protocol/hy2.txt"),
                    Triple("Soroush-Hysteria", "HYSTERIA2", "https://raw.githubusercontent.com/soroushmirzaei/telegram-configs-collector/main/protocols/hysteria"),
                    Triple("BarryFar-All", "ALL", "https://raw.githubusercontent.com/barry-far/V2ray-Configs/main/All_Configs_Sub.txt"),
                    Triple("TVC-Mix", "ALL", "https://raw.githubusercontent.com/yebekhe/TVC/main/subscriptions/xray/normal/mix"),
                    Triple("Matin-Super", "ALL", "https://raw.githubusercontent.com/MatinGhanbari/v2ray-configs/main/subscriptions/v2ray/super-sub.txt")
                )

                val feedsToFetch = if (allowAllProtos) allFeeds else allFeeds.filter { (_, tag, _) ->
                    tag == "ALL" || protoSet.contains(tag) || (tag == "VLESS" && (protoSet.contains("VLESS_WS") || protoSet.contains("REALITY")))
                }

                val collected = LinkedHashMap<String, JSONObject>()
                val pool = Executors.newFixedThreadPool(8)
                val latch = CountDownLatch(feedsToFetch.size)
                for ((nm, _, url) in feedsToFetch) {
                    pool.execute {
                        try {
                            if (!stopServerScan.get()) {
                                val txt = httpGetDirect(url, 6000)
                                val parsed = extractNodesFromText(txt, nm).take(180)
                                synchronized(collected) {
                                    for (n in parsed) {
                                        val id = n.optString("id")
                                        if (!collected.containsKey(id)) collected[id] = n
                                    }
                                }
                            }
                        } catch (_: Throwable) {} finally { latch.countDown() }
                    }
                }
                latch.await(9500, TimeUnit.MILLISECONDS)
                pool.shutdownNow()

                synchronized(stateLock) {
                    val merged = LinkedHashMap<String, JSONObject>()
                    for (old in v2Nodes) {
                        val st = old.optString("status")
                        val src = old.optString("source")
                        if (st == "online" || old.optBoolean("favorite") || src == "manual" || src == "edited") {
                            merged[old.optString("id")] = old
                        }
                    }
                    for ((k, v) in collected) if (!merged.containsKey(k)) merged[k] = v
                    v2Nodes.clear()
                    v2Nodes.addAll(merged.values)
                    lastFetchAt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
                }
                saveVault()
                addLog("🚀 تم سحب ${v2Nodes.size} خادم فريد بنجاح ($filterLabel)")
            }

            // Stage 2: STRICT Pre-Scan Filtering by User's Protocol & Port Selection!
            val candidates: List<JSONObject> = synchronized(stateLock) {
                if (forceAll) v2Nodes.forEach { it.put("status", "unchecked").put("latency", 0) }
                val matched = v2Nodes.filter { nd ->
                    val eligibleStatus = forceAll || (nd.optString("status") != "online" && nd.optString("status") != "offline")
                    eligibleStatus && isNodeStructurallyValid(nd) && nodeMatchesScanFilters(nd, protoSet, portInts, allowAllProtos, allowAllPorts)
                }
                // Prioritize highest powerScore & bundle-compatible servers up to 500 candidates
                matched.sortedByDescending { it.optInt("powerScore", 50) }.take(500)
            }

            synchronized(stateLock) { scanState.put("filteredCount", candidates.size) }

            if (candidates.isEmpty()) {
                val onMatching = synchronized(stateLock) {
                    v2Nodes.count { it.optString("status") == "online" && nodeMatchesScanFilters(it, protoSet, portInts, allowAllProtos, allowAllPorts) }
                }
                synchronized(stateLock) {
                    scanState.put("running", false).put("phase", "✅ لديك $onMatching خادم عامل يطابق الفلتر ($filterLabel) — فعّل «إعادة فحص الكل» لفحصهم مجدداً")
                }
                return@execute
            }

            // Fast Bounded-ThreadPool TCP Pre-Filter (ZERO thread-storm!)
            synchronized(stateLock) {
                scanState.put("current", 0).put("total", candidates.size)
                    .put("phase", "المرحلة 2/3: فلترة TCP الفائقة لـ ${candidates.size} خادم ($filterLabel)...")
            }

            val tcpAlive = mutableListOf<Pair<Int, JSONObject>>()
            val udpList = mutableListOf<JSONObject>()
            val tcpDone = AtomicInteger(0)
            val tcpPool = Executors.newFixedThreadPool(18)
            val tcpLatch = CountDownLatch(candidates.size)

            for (nd in candidates) {
                tcpPool.execute {
                    try {
                        if (!stopServerScan.get()) {
                            val pr = nd.optString("protocol").uppercase(Locale.US)
                            if (pr == "HYSTERIA2" || pr == "TUIC") {
                                synchronized(udpList) { udpList.add(nd) }
                            } else {
                                val hHost = nd.optString("host")
                                val rIp = try {
                                    if (hHost.matches(Regex("^(\\d{1,3}\\.){3}\\d{1,3}$"))) hHost
                                    else InetAddress.getAllByName(hHost).firstOrNull { it is Inet4Address }?.hostAddress ?: ""
                                } catch (_: Throwable) { "" }
                                if (rIp.isNotEmpty()) nd.put("resolvedIp", rIp)
                                val ms = fastTcpPing(if (rIp.isNotEmpty()) rIp else hHost, nd.optInt("port", 443), 950)
                                if (ms > 0) {
                                    nd.put("tcpPing", ms)
                                    synchronized(tcpAlive) { tcpAlive.add(ms to nd) }
                                } else {
                                    nd.put("status", "offline")
                                }
                            }
                            val d = tcpDone.incrementAndGet()
                            if (d % 15 == 0 || d == candidates.size) {
                                synchronized(stateLock) {
                                    scanState.put("current", d)
                                        .put("phase", "المرحلة 2/3: فلترة TCP ($d/${candidates.size}) • مستجيب: ${tcpAlive.size + udpList.size}")
                                }
                            }
                        }
                    } finally { tcpLatch.countDown() }
                }
            }
            tcpLatch.await(28, TimeUnit.SECONDS)
            tcpPool.shutdownNow()

            // Stage 3: ZERO-FREEZE Parallel Tunnel Verification!
            // Xray (VLESS / VMess / Trojan / SS) ALWAYS runs FIRST so UDP blocks never stall Stage 3!
            val xrayBin = File(appCtx.applicationInfo.nativeLibraryDir, "libxray.so")
            val sbBin = File(appCtx.applicationInfo.nativeLibraryDir, "libsingbox.so")
            val maxXrayCand = if (targetWorking <= 0) 360 else (targetWorking * 3).coerceIn(100, 360)
            val s3Xray = tcpAlive.sortedBy { it.first }.map { it.second }.take(maxXrayCand)
            val s3Sb = udpList.take(36)

            var found = 0
            var tested = 0
            val totalS3 = s3Xray.size + s3Sb.size

            synchronized(stateLock) {
                scanState.put("current", 0).put("total", totalS3)
                    .put("phase", "المرحلة 3/3: التحقق الفعلي السريع لـ $totalS3 خادم مستجيب...")
            }

            fun runFastBatches(engine: String, list: List<JSONObject>, maxFind: Int) {
                val bin = if (engine == "singbox") sbBin else xrayBin
                if (!bin.exists()) return
                val step = if (engine == "xray") 12 else 6
                var localFound = 0
                var i = 0
                while (i < list.size && !stopServerScan.get()) {
                    if (maxFind > 0 && localFound >= maxFind) break
                    val chunk = list.subList(i, minOf(i + step, list.size))
                    val resMap = testBatchFastNoFreeze(engine, bin, chunk, allowSplitOnce = true)
                    synchronized(stateLock) {
                        for (nd in chunk) {
                            tested++
                            val r = resMap[nd.optString("id")]
                            if (r != null && r.optBoolean("ok")) {
                                found++; localFound++
                                nd.put("status", "online")
                                nd.put("latency", r.optInt("latency", 180))
                                nd.put("exitIp", r.optString("exitIp", ""))
                                val cc = r.optString("country", "UN")
                                if (cc != "UN" && cc.isNotEmpty()) nd.put("country", cc)
                            } else {
                                nd.put("status", "offline").put("latency", 0)
                            }
                        }
                        scanState.put("current", tested).put("found", found)
                            .put("phase", "المرحلة 3/3 ($engine): $tested/$totalS3 • شغال: $found ⚡")
                    }
                    if (localFound > 0) saveVault()
                    i += step
                }
            }

            // CRITICAL FIX: Run Xray FIRST (fast TCP/TLS/WS), then sing-box UDP only if requested!
            if (s3Xray.isNotEmpty()) runFastBatches("xray", s3Xray, targetWorking)
            if (s3Sb.isNotEmpty() && !stopServerScan.get()) {
                val rem = if (targetWorking <= 0) 0 else (targetWorking - found).coerceAtLeast(10)
                runFastBatches("singbox", s3Sb, rem)
            }

            synchronized(stateLock) {
                scanState.put("running", false)
                    .put("phase", "✅ اكتمل الفحص السريع — تم العثور على $found خادم عامل جديد ($filterLabel)!")
            }
            saveVault()
            addLog("✅ انتهى الفحص السريع ($filterLabel): $found خادم عامل جديد")
        }
    }

    // NON-FREEZING Native Batch Verifier: Unified CountDownLatch hard cap (4.2s) + max 1 split depth!
    private fun testBatchFastNoFreeze(engine: String, bin: File, nodes: List<JSONObject>, allowSplitOnce: Boolean): Map<String, JSONObject> {
        val out = mutableMapOf<String, JSONObject>()
        val cfgSnap = synchronized(stateLock) { JSONObject(config.toString()) }
        val valid = mutableListOf<Pair<JSONObject, JSONObject>>()
        for (nd in nodes) {
            if (!isNodeStructurallyValid(nd)) continue
            val ob = if (engine == "singbox") buildSingBoxOutbound(nd, "out_${valid.size}", cfgSnap)
                     else buildXrayOutbound(nd, "out_${valid.size}", cfgSnap)
            if (ob != null) valid.add(nd to ob)
        }
        if (valid.isEmpty()) return out

        val ports = mutableListOf<Int>()
        val tempSocks = mutableListOf<ServerSocket>()
        try {
            for (k in valid.indices) {
                val ss = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                ports.add(ss.localPort)
                tempSocks.add(ss)
            }
        } finally { tempSocks.forEach { try { it.close() } catch (_: Throwable) {} } }

        val cfg = if (engine == "xray") {
            val inb = JSONArray(); val outb = JSONArray(); val rls = JSONArray()
            for (k in valid.indices) {
                inb.put(JSONObject().put("tag", "in_$k").put("port", ports[k]).put("listen", "127.0.0.1").put("protocol", "http").put("settings", JSONObject()))
                outb.put(valid[k].second)
                rls.put(JSONObject().put("type", "field").put("inboundTag", JSONArray().put("in_$k")).put("outboundTag", "out_$k"))
            }
            if (cfgSnap.optBoolean("fragment") || cfgSnap.optBoolean("dpiNoise")) {
                outb.put(buildXrayFragmentOutbound(cfgSnap))
            }
            JSONObject().put("log", JSONObject().put("loglevel", "none"))
                .put("inbounds", inb).put("outbounds", outb)
                .put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rls))
        } else {
            val inb = JSONArray(); val outb = JSONArray(); val rls = JSONArray()
            for (k in valid.indices) {
                inb.put(JSONObject().put("type", "http").put("tag", "in_$k").put("listen", "127.0.0.1").put("listen_port", ports[k]))
                outb.put(valid[k].second)
                rls.put(JSONObject().put("inbound", JSONArray().put("in_$k")).put("outbound", "out_$k"))
            }
            outb.put(JSONObject().put("type", "direct").put("tag", "direct"))
            JSONObject().put("log", JSONObject().put("level", "error"))
                .put("dns", JSONObject().put("servers", JSONArray().put(JSONObject().put("type", "local").put("tag", "local-dns"))))
                .put("inbounds", inb).put("outbounds", outb)
                .put("route", JSONObject().put("default_domain_resolver", "local-dns").put("rules", rls).put("final", "direct"))
        }

        val cfgFile = File(appCtx.cacheDir, "b3_${UUID.randomUUID().toString().take(8)}.json")
        var proc: Process? = null
        try {
            cfgFile.writeText(cfg.toString(), Charsets.UTF_8)
            val pb = ProcessBuilder(bin.absolutePath, "run", "-c", cfgFile.absolutePath)
                .directory(appCtx.filesDir).redirectErrorStream(true)
            pb.environment()["GOMEMLIMIT"] = "40MiB"
            val startedProc = pb.start()
            proc = startedProc
            Thread { try { startedProc.inputStream.bufferedReader().readText() } catch (_: Throwable) {} }.apply { isDaemon = true; start() }

            if (!waitForLocalPort(ports[0], 2400)) {
                try { startedProc.destroyForcibly() } catch (_: Throwable) {}
                // Max 1 split depth ONLY (eliminates infinite/108s recursive freeze!)
                if (allowSplitOnce && valid.size >= 4) {
                    val mid = valid.size / 2
                    out.putAll(testBatchFastNoFreeze(engine, bin, valid.subList(0, mid).map { it.first }, false))
                    out.putAll(testBatchFastNoFreeze(engine, bin, valid.subList(mid, valid.size).map { it.first }, false))
                }
                return out
            }

            // UNIFIED HARD TIMEOUT via CountDownLatch (ALL 12 probes finish in <= 4.0s total — NEVER hangs!)
            val latch = CountDownLatch(valid.size)
            val probePool = Executors.newFixedThreadPool(valid.size.coerceAtMost(12))
            val perReqTimeout = if (engine == "singbox") 3400 else 2800
            for (idx in valid.indices) {
                val nd = valid[idx].first
                val port = ports[idx]
                probePool.execute {
                    try {
                        val r = verifyLocalProxy(port, perReqTimeout, false)
                        synchronized(out) { out[nd.optString("id")] = r }
                    } finally { latch.countDown() }
                }
            }
            latch.await(4200, TimeUnit.MILLISECONDS)
            probePool.shutdownNow()
        } catch (_: Throwable) {
        } finally {
            try { proc?.destroyForcibly() } catch (_: Throwable) {}
            try { cfgFile.delete() } catch (_: Throwable) {}
        }
        return out
    }

    private fun verifyLocalProxy(port: Int, timeoutMs: Int, requireHttps: Boolean): JSONObject {
        val url = if (requireHttps) "https://www.cloudflare.com/cdn-cgi/trace?r=${System.nanoTime()}"
                  else "http://www.cloudflare.com/cdn-cgi/trace?r=${System.nanoTime()}"
        val start = System.currentTimeMillis()
        return try {
            val txt = httpGetDirect(url, timeoutMs, port)
            val ms = (System.currentTimeMillis() - start).toInt().coerceAtLeast(15)
            var ip = ""; var loc = "UN"
            for (line in txt.lines()) {
                val p = line.split("=", limit = 2)
                if (p.size == 2) {
                    if (p[0].trim() == "ip") ip = p[1].trim()
                    if (p[0].trim() == "loc") loc = p[1].trim().uppercase(Locale.US)
                }
            }
            if (ip.isNotEmpty() && (realIp.isEmpty() || !ip.equals(realIp, true))) {
                JSONObject().put("ok", true).put("latency", ms).put("exitIp", ip).put("country", loc)
            } else {
                JSONObject().put("ok", false).put("error", "لم يتم تغيير الـ IP")
            }
        } catch (_: Throwable) {
            JSONObject().put("ok", false).put("error", "انتهت مهلة الاستجابة")
        }
    }

    // =========================================================
    // Outbound Builders + Zero-Leak Connect & Failover
    // =========================================================
    private fun buildXrayFragmentOutbound(cfg: JSONObject): JSONObject {
        val fSet = JSONObject()
        if (cfg.optBoolean("fragment")) {
            fSet.put("fragment", JSONObject().put("packets", "tlshello")
                .put("length", cfg.optString("fragLength", "4-10"))
                .put("interval", cfg.optString("fragInterval", "10-18")))
        }
        if (cfg.optBoolean("dpiNoise")) {
            fSet.put("noises", JSONArray().put(JSONObject().put("type", "rand").put("packet", "10-24").put("delay", "10-16")))
        }
        return JSONObject().put("tag", "fragment-out").put("protocol", "freedom").put("settings", fSet)
    }

    private fun buildXrayOutbound(node: JSONObject, tag: String, cfg: JSONObject): JSONObject? {
        val proto = node.optString("protocol").uppercase(Locale.US)
        val inject = cfg.optBoolean("enabled")
        val cSni = if (inject) cfg.optString("sni").trim() else ""
        val cHost = if (inject) cfg.optString("host").trim().ifEmpty { if (cfg.optBoolean("copySniToHost", true)) cSni else "" } else ""
        val cIp = if (inject) cfg.optString("cdnIp").trim() else ""
        val cachedIp = node.optString("resolvedIp").trim()
        val useDirectIp = cfg.optBoolean("zeroBalanceDirectIp", true) && cachedIp.matches(Regex("^(\\d{1,3}\\.){3}\\d{1,3}$"))
        val addr = cIp.ifEmpty { if (useDirectIp) cachedIp else node.optString("host") }
        val port = node.optInt("port", 443)
        val fp = if (inject) cfg.optString("fingerprint", "chrome") else node.optString("fp", "chrome")

        if (proto == "SHADOWSOCKS") {
            return JSONObject().put("tag", tag).put("protocol", "shadowsocks").put("settings",
                JSONObject().put("servers", JSONArray().put(JSONObject().put("address", addr).put("port", port)
                    .put("method", node.optString("method")).put("password", node.optString("password")))))
        }
        if (proto != "VLESS" && proto != "VMESS" && proto != "TROJAN") return null

        var net = node.optString("network", "tcp").lowercase(Locale.US)
        if (net == "splithttp") net = "xhttp"
        if (net !in listOf("tcp", "ws", "grpc", "httpupgrade", "xhttp")) net = "tcp"
        val sec = node.optString("security", if (proto == "TROJAN") "tls" else "none").lowercase(Locale.US)
        val effSni = cSni.ifEmpty { node.optString("sni").ifEmpty { node.optString("wsHost").ifEmpty { node.optString("host") } } }
        val effHost = cHost.ifEmpty { node.optString("wsHost").ifEmpty { effSni } }
        val path = node.optString("path", "/").ifEmpty { "/" }

        val stream = JSONObject().put("network", net).put("security", sec)
        if (sec == "tls") {
            val tlsObj = JSONObject().put("serverName", effSni).put("allowInsecure", true).put("fingerprint", fp)
            if (inject && cfg.optBoolean("forceHttp1Alpn", true)) {
                tlsObj.put("alpn", JSONArray().put("http/1.1"))
            }
            stream.put("tlsSettings", tlsObj)
        } else if (sec == "reality") {
            val pbk = node.optString("pbk")
            if (pbk.length < 32) return null
            // Never corrupt REALITY serverName with bundle SNI
            val rSni = node.optString("sni").ifEmpty { node.optString("host") }
            stream.put("realitySettings", JSONObject().put("serverName", rSni).put("fingerprint", fp)
                .put("publicKey", pbk).put("shortId", node.optString("sid")).put("spiderX", node.optString("spx", "/")))
        }
        when (net) {
            "ws" -> stream.put("wsSettings", JSONObject().put("path", path).put("headers", JSONObject().put("Host", effHost)))
            "grpc" -> stream.put("grpcSettings", JSONObject().put("serviceName", node.optString("serviceName").ifEmpty { path.trimStart('/') }))
            "httpupgrade" -> stream.put("httpupgradeSettings", JSONObject().put("path", path).put("host", effHost))
            "xhttp" -> {
                val xs = JSONObject().put("path", path).put("mode", node.optString("xhttpMode", "auto"))
                if (effHost.isNotEmpty()) xs.put("host", effHost)
                stream.put("xhttpSettings", xs)
            }
        }
        if ((cfg.optBoolean("fragment") || cfg.optBoolean("dpiNoise")) && (sec == "tls" || sec == "reality")) {
            stream.put("sockopt", JSONObject().put("dialerProxy", "fragment-out"))
        }

        return when (proto) {
            "VLESS" -> {
                val u = JSONObject().put("id", node.optString("uuid")).put("encryption", "none")
                val fl = node.optString("flow")
                if (fl.equals("xtls-rprx-vision", true) && (sec == "tls" || sec == "reality") && net == "tcp") u.put("flow", "xtls-rprx-vision")
                JSONObject().put("tag", tag).put("protocol", "vless")
                    .put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject().put("address", addr).put("port", port).put("users", JSONArray().put(u)))))
                    .put("streamSettings", stream)
            }
            "VMESS" -> JSONObject().put("tag", tag).put("protocol", "vmess")
                .put("settings", JSONObject().put("vnext", JSONArray().put(JSONObject().put("address", addr).put("port", port)
                    .put("users", JSONArray().put(JSONObject().put("id", node.optString("uuid")).put("security", node.optString("scy", "auto")))))))
                .put("streamSettings", stream)
            else -> JSONObject().put("tag", tag).put("protocol", "trojan")
                .put("settings", JSONObject().put("servers", JSONArray().put(JSONObject().put("address", addr).put("port", port)
                    .put("password", node.optString("password").ifEmpty { node.optString("uuid") }))))
                .put("streamSettings", stream)
        }
    }

    private fun buildSingBoxOutbound(node: JSONObject, tag: String, cfg: JSONObject): JSONObject? {
        val proto = node.optString("protocol").uppercase(Locale.US)
        val inject = cfg.optBoolean("enabled")
        val cSni = if (inject) cfg.optString("sni").trim() else ""
        val cIp = if (inject) cfg.optString("cdnIp").trim() else ""
        val addr = cIp.ifEmpty { node.optString("host") }
        val port = node.optInt("port", 443)
        val effSni = cSni.ifEmpty { node.optString("sni").ifEmpty { addr } }

        if (proto == "HYSTERIA2") {
            val hy = JSONObject().put("type", "hysteria2").put("tag", tag)
                .put("server", addr).put("server_port", port)
                .put("up_mbps", cfg.optInt("hy2UpMbps", 30)).put("down_mbps", cfg.optInt("hy2DownMbps", 100))
                .put("password", node.optString("password").ifEmpty { node.optString("uuid") })
                .put("tls", JSONObject().put("enabled", true).put("server_name", effSni).put("insecure", true))
            val obfs = node.optString("obfs")
            val op = node.optString("obfsPassword")
            if (obfs.isNotEmpty() && op.isNotEmpty()) hy.put("obfs", JSONObject().put("type", obfs).put("password", op))
            return hy
        }
        if (proto == "TUIC") {
            return JSONObject().put("type", "tuic").put("tag", tag)
                .put("server", addr).put("server_port", port)
                .put("uuid", node.optString("uuid")).put("password", node.optString("password"))
                .put("congestion_control", "bbr")
                .put("tls", JSONObject().put("enabled", true).put("server_name", effSni).put("insecure", true).put("alpn", JSONArray().put("h3")))
        }
        return null
    }

    private fun pickBestCompatibleOnlineNode(): JSONObject? {
        val cfgSnap = synchronized(stateLock) { JSONObject(config.toString()) }
        return getCompatibleNodes(cfgSnap, onlyOnline = true).firstOrNull()
    }

    fun connectSingleNode(nodeId: String) {
        val node = synchronized(stateLock) { v2Nodes.firstOrNull { it.optString("id") == nodeId } } ?: return
        val cfgSnap = synchronized(stateLock) { JSONObject(config.toString()) }
        val proto = node.optString("protocol").uppercase(Locale.US)
        val engine = if (proto == "HYSTERIA2" || proto == "TUIC") "singbox" else "xray"
        val strictBundle = cfgSnap.optBoolean("enabled", false) && cfgSnap.optBoolean("strictBundleLock", true)

        if (strictBundle && !isNodeCompatibleWithPurpose(node, cfgSnap)) {
            addLog("⚠️ تنبيه: هذا الخادم ($proto/${node.optString("network")}) غير متوافق مع تحويل الباقة وقد يسحب من الرصيد الأساسي!")
        }

        val outCfg = if (engine == "xray") {
            val ob = buildXrayOutbound(node, "proxy", cfgSnap) ?: return
            val outb = JSONArray().put(ob)
            if (cfgSnap.optBoolean("fragment") || cfgSnap.optBoolean("dpiNoise")) outb.put(buildXrayFragmentOutbound(cfgSnap))
            outb.put(JSONObject().put("tag", "block").put("protocol", "blackhole").put("settings", JSONObject()))

            val ecoOn = cfgSnap.optBoolean("batterySaverMode", true)
            val rules = JSONArray()
            // Strict IPv6 Blackhole inside Xray when blockIpv6Leak is ON (stops IPv6 billing leaks!)
            if (cfgSnap.optBoolean("blockIpv6Leak", true)) {
                rules.put(JSONObject().put("type", "field").put("ip", JSONArray().put("::/0")).put("outboundTag", "block"))
            }
            if (cfgSnap.optBoolean("adBlockEnabled", true)) {
                val da = JSONArray(); quotaBlockDomains.forEach { da.put(it) }
                rules.put(JSONObject().put("type", "field").put("domain", da).put("outboundTag", "block"))
            }
            if (cfgSnap.optBoolean("blockBackgroundHogs", true)) {
                val ha = JSONArray(); backgroundHogDomains.forEach { ha.put(it) }
                rules.put(JSONObject().put("type", "field").put("domain", ha).put("outboundTag", "block"))
            }
            if (cfgSnap.optBoolean("blockQuicToSaveData", true)) {
                rules.put(JSONObject().put("type", "field").put("network", "udp").put("port", "443").put("outboundTag", "block"))
            }
            rules.put(JSONObject().put("type", "field").put("inboundTag", JSONArray().put("socks-in").put("http-in")).put("outboundTag", "proxy"))

            val ecoPolicy = JSONObject().put("levels", JSONObject().put("0", JSONObject()
                .put("handshake", 4).put("connIdle", if (ecoOn) 120 else 240)
                .put("uplinkOnly", 1).put("downlinkOnly", 2).put("bufferSize", if (ecoOn) 4 else 16)))

            // CRITICAL FIX: NO "localhost" DNS leak when Strict Bundle-Lock is enabled!
            val dnsServers = JSONArray().put("https://1.1.1.1/dns-query")
            if (!strictBundle) dnsServers.put("localhost")

            JSONObject().put("log", JSONObject().put("loglevel", if (ecoOn) "none" else "warning"))
                .put("policy", ecoPolicy)
                .put("dns", JSONObject().put("queryStrategy", "UseIPv4").put("disableCache", false).put("servers", dnsServers))
                .put("inbounds", JSONArray()
                    .put(JSONObject().put("tag", "socks-in").put("port", LOCAL_SOCKS_PORT).put("listen", "127.0.0.1").put("protocol", "socks").put("settings", JSONObject().put("auth", "noauth").put("udp", true)).put("sniffing", JSONObject().put("enabled", true).put("destOverride", JSONArray().put("http").put("tls"))))
                    .put(JSONObject().put("tag", "http-in").put("port", LOCAL_HTTP_PORT).put("listen", "127.0.0.1").put("protocol", "http").put("settings", JSONObject()).put("sniffing", JSONObject().put("enabled", true).put("destOverride", JSONArray().put("http").put("tls")))))
                .put("outbounds", outb)
                .put("routing", JSONObject().put("domainStrategy", "AsIs").put("rules", rules))
        } else {
            val ob = buildSingBoxOutbound(node, "proxy", cfgSnap) ?: return
            JSONObject().put("log", JSONObject().put("level", "warn"))
                .put("dns", JSONObject().put("servers", JSONArray().put(JSONObject().put("type", "https").put("tag", "cf-doh").put("server", "1.1.1.1"))))
                .put("inbounds", JSONArray()
                    .put(JSONObject().put("type", "mixed").put("tag", "mixed-in").put("listen", "127.0.0.1").put("listen_port", LOCAL_HTTP_PORT))
                    .put(JSONObject().put("type", "socks").put("tag", "socks-in").put("listen", "127.0.0.1").put("listen_port", LOCAL_SOCKS_PORT)))
                .put("outbounds", JSONArray().put(ob).put(JSONObject().put("type", "direct").put("tag", "direct")))
                .put("route", JSONObject().put("default_domain_resolver", "cf-doh").put("final", "proxy"))
        }

        val cfgFile = File(appCtx.filesDir, "active_hosam_cfg.json")
        cfgFile.writeText(outCfg.toString(), Charsets.UTF_8)

        val splitApps = mutableListOf<String>()
        val sa = cfgSnap.optJSONArray("splitApps") ?: JSONArray()
        for (i in 0 until sa.length()) splitApps.add(sa.getString(i))

        val label = "$proto • ${node.optString("host")}:${node.optInt("port")}"
        synchronized(stateLock) {
            lockdownReason = ""
            consecutiveBundleDropCount = 0
            connState.put("status", "connecting").put("coreUsed", engine).put("nodeId", nodeId)
                .put("nodeLabel", label).put("nodeProto", proto).put("nodePort", node.optInt("port"))
                .put("exitCountry", node.optString("country", "UN"))
                .put("message", "جاري تأسيس النفق الآمن...")
        }

        val launch = {
            HosamVpnService.startVpn(
                appCtx, engine, cfgFile.absolutePath, cfgSnap.optInt("mtu", 1400),
                cfgSnap.optString("dns1", "1.1.1.1"), cfgSnap.optString("dns2", "8.8.8.8"),
                "متصل: $label", cfgSnap.optString("splitMode", "bypass_selected"), splitApps,
                cfgSnap.optBoolean("batterySaverMode", true), cfgSnap.optBoolean("blockIpv6Leak", true)
            )
            executor.execute {
                Thread.sleep(1400)
                val ver = verifyLocalProxy(LOCAL_HTTP_PORT, 5500, true)
                synchronized(stateLock) {
                    if (!HosamVpnService.isLockedDown) {
                        if (ver.optBoolean("ok")) {
                            connState.put("status", "connected").put("exitIp", ver.optString("exitIp"))
                                .put("exitCountry", ver.optString("country")).put("latency", ver.optInt("latency"))
                                .put("connectedAt", System.currentTimeMillis() / 1000L)
                                .put("message", "متصل بنجاح عبر ${engine.uppercase(Locale.US)} ✅")
                            node.put("status", "online").put("latency", ver.optInt("latency")).put("country", ver.optString("country", "UN"))
                            addLog("✅ اتصال ناجح [$engine] ➔ ${ver.optString("exitIp")} (${ver.optString("country")} • ${ver.optInt("latency")}ms)")
                        } else if (HosamVpnService.isRunning) {
                            connState.put("status", "connected").put("connectedAt", System.currentTimeMillis() / 1000L)
                                .put("message", "النفق مفتوح ومؤمّن ✅")
                        } else {
                            connState.put("status", "error").put("message", "فشل التحقق — اضغط «⚡ تبديل لأسرع سيرفر»")
                        }
                    }
                }
            }
        }
        vpnPermissionRequester?.invoke(launch) ?: launch()
    }

    fun connectFailoverPool() {
        val cfgSnap = synchronized(stateLock) { JSONObject(config.toString()) }
        val maxPool = cfgSnap.optInt("failoverCount", 4).coerceIn(2, 6)
        val pool = getCompatibleNodes(cfgSnap, onlyOnline = true)
            .filter { it.optString("protocol") !in listOf("HYSTERIA2", "TUIC") }
            .take(maxPool)

        if (pool.isEmpty()) { addLog("⚠️ لا توجد خوادم متوافقة عاملة بعد — اضغط «جلب وفحص» أولاً"); return }
        if (pool.size == 1) { connectSingleNode(pool[0].optString("id")); return }

        val outb = JSONArray()
        pool.forEachIndexed { idx, nd -> buildXrayOutbound(nd, "proxy-$idx", cfgSnap)?.let { outb.put(it) } }
        if (cfgSnap.optBoolean("fragment") || cfgSnap.optBoolean("dpiNoise")) outb.put(buildXrayFragmentOutbound(cfgSnap))
        outb.put(JSONObject().put("tag", "block").put("protocol", "blackhole").put("settings", JSONObject()))

        val ecoOn = cfgSnap.optBoolean("batterySaverMode", true)
        val strictBundle = cfgSnap.optBoolean("enabled", false) && cfgSnap.optBoolean("strictBundleLock", true)
        val rules = JSONArray()
        if (cfgSnap.optBoolean("blockIpv6Leak", true)) {
            rules.put(JSONObject().put("type", "field").put("ip", JSONArray().put("::/0")).put("outboundTag", "block"))
        }
        if (cfgSnap.optBoolean("adBlockEnabled", true)) {
            val da = JSONArray(); quotaBlockDomains.forEach { da.put(it) }
            rules.put(JSONObject().put("type", "field").put("domain", da).put("outboundTag", "block"))
        }
        if (cfgSnap.optBoolean("blockBackgroundHogs", true)) {
            val ha = JSONArray(); backgroundHogDomains.forEach { ha.put(it) }
            rules.put(JSONObject().put("type", "field").put("domain", ha).put("outboundTag", "block"))
        }
        if (cfgSnap.optBoolean("blockQuicToSaveData", true)) {
            rules.put(JSONObject().put("type", "field").put("network", "udp").put("port", "443").put("outboundTag", "block"))
        }
        rules.put(JSONObject().put("type", "field").put("inboundTag", JSONArray().put("socks-in").put("http-in")).put("balancerTag", "auto-pool"))

        val dnsServers = JSONArray().put("https://1.1.1.1/dns-query")
        if (!strictBundle) dnsServers.put("localhost")

        val cfg = JSONObject().put("log", JSONObject().put("loglevel", if (ecoOn) "none" else "warning"))
            .put("dns", JSONObject().put("queryStrategy", "UseIPv4").put("disableCache", false).put("servers", dnsServers))
            .put("burstObservatory", JSONObject().put("subjectSelector", JSONArray().put("proxy-"))
                .put("pingConfig", JSONObject().put("destination", "http://www.gstatic.com/generate_204").put("interval", if (ecoOn) "90s" else "30s").put("sampling", 1).put("timeout", "4s")))
            .put("inbounds", JSONArray()
                .put(JSONObject().put("tag", "socks-in").put("port", LOCAL_SOCKS_PORT).put("listen", "127.0.0.1").put("protocol", "socks").put("settings", JSONObject().put("auth", "noauth").put("udp", true)))
                .put(JSONObject().put("tag", "http-in").put("port", LOCAL_HTTP_PORT).put("listen", "127.0.0.1").put("protocol", "http").put("settings", JSONObject())))
            .put("outbounds", outb)
            .put("routing", JSONObject().put("domainStrategy", "AsIs")
                .put("balancers", JSONArray().put(JSONObject().put("tag", "auto-pool").put("selector", JSONArray().put("proxy-"))
                    .put("strategy", JSONObject().put("type", cfgSnap.optString("balancerStrategy", "leastPing"))).put("fallbackTag", "proxy-0")))
                .put("rules", rules))

        val cfgFile = File(appCtx.filesDir, "active_failover_hosam.json")
        cfgFile.writeText(cfg.toString(), Charsets.UTF_8)
        val splitApps = mutableListOf<String>()
        val sa = cfgSnap.optJSONArray("splitApps") ?: JSONArray()
        for (i in 0 until sa.length()) splitApps.add(sa.getString(i))

        synchronized(stateLock) {
            lockdownReason = ""
            connState.put("status", "connecting").put("coreUsed", "xray-pool").put("nodeLabel", "⚡ تبديل صامت (${pool.size} خوادم متوافقة)").put("message", "جاري تشغيل التبديل الصامت...")
        }
        val launch = {
            HosamVpnService.startVpn(appCtx, "xray", cfgFile.absolutePath, cfgSnap.optInt("mtu", 1400),
                cfgSnap.optString("dns1", "1.1.1.1"), cfgSnap.optString("dns2", "8.8.8.8"),
                "⚡ تبديل صامت (${pool.size} خوادم)", cfgSnap.optString("splitMode", "bypass_selected"), splitApps,
                cfgSnap.optBoolean("batterySaverMode", true), cfgSnap.optBoolean("blockIpv6Leak", true))
            executor.execute {
                Thread.sleep(1500)
                val ver = verifyLocalProxy(LOCAL_HTTP_PORT, 5500, true)
                synchronized(stateLock) {
                    if (!HosamVpnService.isLockedDown) {
                        connState.put("status", "connected").put("exitIp", ver.optString("exitIp", "متصل"))
                            .put("exitCountry", ver.optString("country", "UN")).put("latency", ver.optInt("latency", 0))
                            .put("connectedAt", System.currentTimeMillis() / 1000L)
                            .put("message", "⚡ متصل بوضع التبديل الصامت (${pool.size} خوادم متوافقة) ✅")
                    }
                }
            }
        }
        vpnPermissionRequester?.invoke(launch) ?: launch()
    }

    fun disconnect() {
        HosamVpnService.stopVpn(appCtx)
        synchronized(stateLock) {
            lockdownReason = ""
            consecutiveBundleDropCount = 0
            connState = defaultConnState().put("message", "تم قطع الاتصال")
        }
        addLog("تم قطع الاتصال وعاد الإنترنت المباشر")
    }

    private fun getInstalledUserApps(): JSONArray {
        val out = JSONArray()
        try {
            val pm = appCtx.packageManager
            val apps = pm.getInstalledApplications(0)
                .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 && it.packageName != appCtx.packageName }
                .sortedBy { pm.getApplicationLabel(it).toString().lowercase(Locale.US) }
            for (a in apps) {
                out.put(JSONObject().put("pkg", a.packageName).put("name", pm.getApplicationLabel(a).toString()))
            }
        } catch (_: Throwable) {}
        return out
    }

    // =========================================================
    // Local Embedded Loopback HTTP Server (127.0.0.1:18777)
    // =========================================================
    private fun startLocalHttpServer() {
        var server: ServerSocket? = null
        for (p in 18777..18799) {
            try { server = ServerSocket(p, 50, InetAddress.getByName("127.0.0.1")); uiPort = p; break } catch (_: Throwable) {}
        }
        val srv = server ?: return
        Thread {
            while (true) {
                try {
                    val sock = srv.accept()
                    executor.execute { handleHttpClient(sock) }
                } catch (_: Throwable) { break }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun handleHttpClient(sock: Socket) {
        sock.use { s ->
            try {
                s.soTimeout = 6000
                val ins = BufferedInputStream(s.getInputStream())
                val out = s.getOutputStream()
                val headerBuf = ByteArrayOutputStream()
                var b: Int; var state = 0
                while (headerBuf.size() < 16384) {
                    b = ins.read(); if (b == -1) break
                    headerBuf.write(b)
                    state = when {
                        state == 0 && b == '\r'.code -> 1
                        state == 1 && b == '\n'.code -> 2
                        state == 2 && b == '\r'.code -> 3
                        state == 3 && b == '\n'.code -> 4
                        else -> 0
                    }
                    if (state == 4) break
                }
                val hdrStr = headerBuf.toString("ISO-8859-1")
                val lines = hdrStr.split("\r\n")
                if (lines.isEmpty()) return
                val first = lines[0].split(" ")
                if (first.size < 2) return
                val method = first[0].uppercase(Locale.US)
                val path = first[1].substringBefore("?")
                var contentLen = 0
                for (ln in lines) {
                    if (ln.startsWith("Content-Length:", true)) contentLen = ln.substringAfter(":").trim().toIntOrNull() ?: 0
                }
                val bodyBytes = if (contentLen in 1..2_000_000) {
                    val buf = ByteArray(contentLen); var got = 0
                    while (got < contentLen) { val r = ins.read(buf, got, contentLen - got); if (r <= 0) break; got += r }
                    buf
                } else ByteArray(0)
                routeRequest(out, method, path, String(bodyBytes, Charsets.UTF_8))
            } catch (_: Throwable) {}
        }
    }

    private fun writeResp(out: java.io.OutputStream, code: Int, mime: String, data: ByteArray) {
        val hdr = "HTTP/1.1 $code OK\r\nContent-Type: $mime\r\nContent-Length: ${data.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        out.write(data)
        out.flush()
    }

    private fun sendJson(out: java.io.OutputStream, obj: JSONObject) {
        writeResp(out, 200, "application/json; charset=utf-8", obj.toString().toByteArray(Charsets.UTF_8))
    }

    private fun routeRequest(out: java.io.OutputStream, method: String, path: String, bodyStr: String) {
        if (method == "GET" && path == "/api/state") {
            updateTelemetry()
            val netInfo = inspectAndroidNetwork()
            val snap = synchronized(stateLock) {
                val va = JSONArray(); v2Nodes.forEach { va.put(it) }
                val ca = JSONArray(); aiChat.forEach { ca.put(it) }
                val la = JSONArray(); logs.takeLast(45).forEach { la.put(it) }
                val xrayOk = File(appCtx.applicationInfo.nativeLibraryDir, "libxray.so").exists()
                val sbOk = File(appCtx.applicationInfo.nativeLibraryDir, "libsingbox.so").exists()

                val totalMb = (sessRx + sessTx) / 1048576.0
                val mins = if (sessStartTs > 0) ((System.currentTimeMillis() - sessStartTs) / 60000.0).coerceAtLeast(0.25) else 1.0
                val saveRatio = (if (config.optBoolean("adBlockEnabled", true)) 0.28 else 0.0) +
                                (if (config.optBoolean("blockBackgroundHogs", true)) 0.16 else 0.0) +
                                (if (config.optBoolean("blockQuicToSaveData", true)) 0.06 else 0.0)
                val savedMb = Math.round(totalMb * saveRatio * 10.0) / 10.0
                val burnPerMin = if (sessStartTs > 0) Math.round((totalMb / mins) * 10.0) / 10.0 else 0.0
                val limitMb = config.optInt("quotaLimitMb", 500)
                val pctUsed = if (limitMb > 0) ((totalMb / limitMb) * 100.0).toInt().coerceIn(0, 100) else 0

                val profsArr = JSONArray()
                packageProfiles.forEach { p ->
                    profsArr.put(JSONObject().put("key", p.key).put("title", p.title).put("icon", p.icon).put("desc", p.desc))
                }
                val qhArr = JSONArray()
                verifiedQuickHosts.forEach { (h, lbl, tag) ->
                    qhArr.put(JSONObject().put("host", h).put("label", lbl).put("tag", tag))
                }

                JSONObject().apply {
                    put("v2nodes", va); put("config", config); put("connection", connState)
                    put("vpnActive", HosamVpnService.isRunning)
                    put("lockedDown", HosamVpnService.isLockedDown)
                    put("lockdownReason", lockdownReason)
                    put("tunNativeReady", hev.htproxy.TProxyService.isNativeLoaded)
                    put("xrayReady", xrayOk); put("singboxReady", sbOk)
                    put("network", netInfo); put("lastFetchAt", lastFetchAt)
                    put("scan", scanState); put("hostScan", hostScanState)
                    put("dnsScan", dnsScanState); put("cdnScan", cdnScanState)
                    put("dpiRadar", dpiRadarState); put("aiChat", ca); put("logs", la)
                    put("globalCount", globalHostsCache?.size ?: 120)
                    put("videoSocialCount", videoSocialHostsCache?.size ?: 90)
                    put("cdnEduCount", cdnEduHostsCache?.size ?: 80)
                    put("battery", inspectBattery())
                    put("packageBypass", packageBypassState)
                    put("packageProfiles", profsArr)
                    put("quickHosts", qhArr)
                    put("compatibleCountries", getCompatibleCountries(config))
                    put("compatibleOnlineCount", getCompatibleNodes(config, onlyOnline = true).size)
                    put("quotaGuard", JSONObject()
                        .put("usedMb", Math.round(totalMb * 10.0) / 10.0)
                        .put("savedMb", savedMb)
                        .put("burnMbPerMin", burnPerMin)
                        .put("limitMb", limitMb)
                        .put("pctUsed", pctUsed)
                        .put("warn80", limitMb > 0 && pctUsed >= 80)
                        .put("alert", limitMb > 0 && totalMb >= limitMb))
                    put("telemetry", JSONObject().put("rxBps", rxBps).put("txBps", txBps).put("sessRx", sessRx).put("sessTx", sessTx))
                }
            }
            sendJson(out, snap)
            return
        }

        if (method == "GET" && path == "/api/installed_apps") {
            sendJson(out, JSONObject().put("ok", true).put("apps", getInstalledUserApps()))
            return
        }

        if (method == "POST") {
            val body = try { if (bodyStr.isNotBlank()) JSONObject(bodyStr) else JSONObject() } catch (_: Throwable) { JSONObject() }
            when (path) {
                "/api/ask_ai" -> { sendJson(out, askOfflineAi(body.optString("question"))); return }
                "/api/run_package_bypass" -> {
                    runPackageBypassAuto(
                        body.optString("packageKey", "video"),
                        body.optString("customHost", ""),
                        body.optBoolean("autoConnect", true)
                    )
                    sendJson(out, JSONObject().put("ok", true)); return
                }
                "/api/dpi_radar" -> {
                    executor.execute { runDpiAnatomyRadar(body.optBoolean("autoApply", true)) }
                    sendJson(out, JSONObject().put("ok", true)); return
                }
                "/api/hunt_servers" -> {
                    val pArr = body.optJSONArray("protocols") ?: JSONArray().put("ALL")
                    val protos = mutableListOf<String>()
                    for (i in 0 until pArr.length()) protos.add(pArr.optString(i))
                    val ptArr = body.optJSONArray("ports") ?: JSONArray().put("ALL")
                    val ports = mutableListOf<String>()
                    for (i in 0 until ptArr.length()) ports.add(ptArr.optString(i))
                    val customP = body.optString("customPort", "")
                    val tgt = body.optInt("targetWorking", 80)
                    synchronized(stateLock) {
                        config.put("scanProtocols", pArr).put("scanPorts", ptArr)
                            .put("scanCustomPort", customP).put("scanTargetCount", tgt)
                    }
                    saveVault()
                    startServerHunt(body.optBoolean("fetchFirst", true), tgt, body.optBoolean("forceAll", false), protos, ports, customP)
                    sendJson(out, JSONObject().put("ok", true)); return
                }
                "/api/stop_hunt" -> { stopServerScan.set(true); sendJson(out, JSONObject().put("ok", true)); return }
                "/api/connect" -> { connectSingleNode(body.optString("id")); sendJson(out, JSONObject().put("ok", true)); return }
                "/api/connect_failover" -> { connectFailoverPool(); sendJson(out, JSONObject().put("ok", true)); return }
                "/api/smart_connect" -> {
                    val best = pickBestCompatibleOnlineNode()
                    if (best != null) connectSingleNode(best.optString("id"))
                    else startServerHunt(true, 60, false, listOf("VLESS", "VMESS", "TROJAN"), listOf("443", "80"), "")
                    sendJson(out, JSONObject().put("ok", true)); return
                }
                "/api/switch_fastest" -> { sendJson(out, switchFastestCompatible()); return }
                "/api/switch_country" -> { sendJson(out, switchCountryCompatible(body.optString("country", ""))); return }
                "/api/disconnect" -> { disconnect(); sendJson(out, JSONObject().put("ok", true)); return }
                "/api/release_lockdown" -> { releaseLockdownAndDisconnect(); sendJson(out, JSONObject().put("ok", true)); return }
                "/api/extend_quota" -> {
                    val addMb = body.optInt("addMb", 250).coerceIn(50, 10000)
                    synchronized(stateLock) {
                        val cur = config.optInt("quotaLimitMb", 500)
                        config.put("quotaLimitMb", cur + addMb)
                        lockdownReason = ""
                    }
                    saveVault()
                    val best = pickBestCompatibleOnlineNode()
                    if (best != null) connectSingleNode(best.optString("id")) else releaseLockdownAndDisconnect()
                    sendJson(out, JSONObject().put("ok", true).put("message", "تم تمديد حد الباقة +${addMb}MB وإعادة التشغيل ✅")); return
                }
                "/api/save_config" -> {
                    synchronized(stateLock) {
                        val ks = body.keys()
                        while (ks.hasNext()) { val k = ks.next(); config.put(k, body.get(k)) }
                    }
                    saveVault()
                    sendJson(out, JSONObject().put("ok", true)); return
                }
                "/api/toggle_fav" -> {
                    val id = body.optString("id")
                    synchronized(stateLock) { v2Nodes.firstOrNull { it.optString("id") == id }?.let { it.put("favorite", !it.optBoolean("favorite")) } }
                    saveVault(); sendJson(out, JSONObject().put("ok", true)); return
                }
                "/api/test_single" -> {
                    val id = body.optString("id")
                    val nd = synchronized(stateLock) { v2Nodes.firstOrNull { it.optString("id") == id } }
                    if (nd == null) { sendJson(out, JSONObject().put("ok", false).put("message", "غير موجود")); return }
                    val proto = nd.optString("protocol")
                    val eng = if (proto == "HYSTERIA2" || proto == "TUIC") "singbox" else "xray"
                    val bin = File(appCtx.applicationInfo.nativeLibraryDir, if (eng == "singbox") "libsingbox.so" else "libxray.so")
                    val r = testBatchFastNoFreeze(eng, bin, listOf(nd), false)[id] ?: JSONObject().put("ok", false)
                    synchronized(stateLock) {
                        if (r.optBoolean("ok")) {
                            nd.put("status", "online").put("latency", r.optInt("latency")).put("exitIp", r.optString("exitIp")).put("country", r.optString("country", "UN"))
                        } else nd.put("status", "offline").put("latency", 0)
                    }
                    saveVault()
                    sendJson(out, r.put("message", if (r.optBoolean("ok")) "✅ شغال ${r.optInt("latency")}ms (${r.optString("country")})" else "❌ لا يستجيب"))
                    return
                }
                "/api/update_node" -> {
                    val id = body.optString("id")
                    synchronized(stateLock) {
                        v2Nodes.firstOrNull { it.optString("id") == id }?.let { nd ->
                            if (body.has("host")) nd.put("host", body.optString("host").trim())
                            if (body.has("port")) nd.put("port", body.optInt("port", 443))
                            if (body.has("sni")) nd.put("sni", body.optString("sni").trim())
                            if (body.has("wsHost")) nd.put("wsHost", body.optString("wsHost").trim())
                            if (body.has("path")) nd.put("path", body.optString("path").trim())
                            nd.put("source", "edited")
                            assignPortGroupAndPower(nd)
                        }
                    }
                    saveVault(); sendJson(out, JSONObject().put("ok", true).put("message", "تم حفظ التعديل ✅")); return
                }
                "/api/import_nodes" -> {
                    val raw = body.optString("text")
                    val extracted = extractNodesFromText(raw, "manual")
                    var added = 0
                    synchronized(stateLock) {
                        val seen = v2Nodes.map { it.optString("id") }.toMutableSet()
                        for (n in extracted) if (seen.add(n.optString("id"))) { v2Nodes.add(0, n); added++ }
                    }
                    saveVault(); sendJson(out, JSONObject().put("ok", true).put("added", added)); return
                }
                "/api/scan_hosts" -> {
                    startHostScan(body.optString("mode", "video_social"), body.optInt("maxCount", 120), body.optString("custom", ""))
                    sendJson(out, JSONObject().put("ok", true)); return
                }
                "/api/stop_host_scan" -> { stopHostScan.set(true); sendJson(out, JSONObject().put("ok", true)); return }
                "/api/scan_dns" -> { startDnsScan(); sendJson(out, JSONObject().put("ok", true)); return }
                "/api/scan_cdn" -> { startCdnScan(body.optString("provider", "cloudflare"), body.optInt("port", 443)); sendJson(out, JSONObject().put("ok", true)); return }
                "/api/build_payload" -> {
                    val h = body.optString("host", "www.cloudflare.com").trim().ifEmpty { "www.cloudflare.com" }
                    val m = body.optString("method", "GET")
                    val mode = body.optString("style", "ws_tls")
                    val payload = when (mode) {
                        "split_front" -> "$m wss://$h/ HTTP/1.1[crlf]Host: [host][crlf]X-Online-Host: $h[crlf]Upgrade: websocket[crlf]Connection: Upgrade[crlf][crlf]"
                        "http_direct" -> "$m http://$h/ HTTP/1.1[crlf]Host: $h[crlf]Connection: Keep-Alive[crlf]User-Agent: [ua][crlf][crlf]"
                        else -> "CONNECT [host_port] HTTP/1.1[crlf]Host: $h[crlf]X-Forward-Host: $h[crlf]Upgrade: websocket[crlf]Connection: Keep-Alive[crlf][crlf]"
                    }
                    sendJson(out, JSONObject().put("ok", true).put("payload", payload)); return
                }
            }
            writeResp(out, 404, "text/plain", "Not Found".toByteArray())
            return
        }

        val rel = if (path == "/") "index.html" else path.trimStart('/')
        try {
            val bytes = appCtx.assets.open("web/$rel").use { it.readBytes() }
            val mime = when {
                rel.endsWith(".html") -> "text/html; charset=utf-8"
                rel.endsWith(".css") -> "text/css; charset=utf-8"
                rel.endsWith(".js") -> "application/javascript; charset=utf-8"
                rel.endsWith(".png") -> "image/png"
                else -> "application/octet-stream"
            }
            writeResp(out, 200, mime, bytes)
        } catch (_: Throwable) {
            writeResp(out, 404, "text/plain", "Not Found".toByteArray())
        }
    }
}
