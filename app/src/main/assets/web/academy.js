// Interactive Student Academy: Protocols, Transports, Ports & Bundle-Lock Protection
window.HOSAM_ACADEMY = {
  protocols: [
    {
      id: "VLESS",
      badge: "الأكثر مرونة وتوافقاً",
      color: "emerald",
      name: "VLESS (Xray-Core)",
      ports: "443 (TLS) • 80 / 8080 / 8880 (WS) • 2053 / 2083 / 2087 / 2096",
      bestFor: "تحويل الباقات (فيديو / سوشيال) + شبكات CDN + استهلاك بطارية ومعالج منخفض جداً",
      specs: "بروتوكول خفيف جداً بدون طبقة تشفير مكررة (يعتمد على TLS الخارجية)، يدعم كل وسائل النقل (WS / XHTTP / gRPC / TCP) ومعرّف UUID.",
      example: "مثال عملي: لتشغيل باقة الفيديو (YouTube) اختر بروتوكول VLESS + نقل WebSocket (WS) + بورت 443 + حقن SNI: m.youtube.com + TLS Fragment.",
      bundleCompat: "✅ ممتاز لتحويل الباقات (مع WS/TLS أو HTTPUpgrade)"
    },
    {
      id: "REALITY",
      badge: "الأقوى ضد الحجب الصعب",
      color: "cyan",
      name: "VLESS + REALITY (XTLS Vision)",
      ports: "443 (أساسي) • 8443 • 2053",
      bestFor: "تخطي الرقابة الشديدة وDPI العميق على الإنترنت العادي أو Wi-Fi",
      specs: "يتقمّص شهادة TLS الحقيقية لموقع عالمي (مثل microsoft.com أو apple.com) بمفتاح عام (Public Key / pbk) دون الحاجة لشهادة على الخادم.",
      example: "مثال عملي: في الشبكات التي تحجب VPN التقليدي، اختر فلتر «REALITY» وبورت 443 لتحصل على اتصال سريع وغير قابل للاكتشاف تقريباً.",
      bundleCompat: "⚠️ لا يُستخدم لتحويل باقات اليوتيوب لأنه يرفض استبدال الـ SNI!"
    },
    {
      id: "VMESS",
      badge: "بطل بورت 80 والـ CDN",
      color: "primary",
      name: "VMess (V2Ray / Xray)",
      ports: "80 • 8080 • 8880 • 443 • 2082 • 2086",
      bestFor: "حقن HTTP Host على بورت 80 (بدون TLS) + خوادم Cloudflare/CDN + تحويل الباقات",
      specs: "يحتوي تشفيراً داخلياً مدمجاً (AEAD / Auto) ومصادقة زمنية؛ لذلك يظل مشفّراً وآمناً حتى على بورت 80 غير المشفّر!",
      example: "مثال عملي: إذا كانت شبكتك تقيّد بورت 443 أو تبطئ TLS، اختر فلتر «VMess» + بورت «80» مع نقل WebSocket وحقن Host: www.cloudflare.com.",
      bundleCompat: "✅ ممتاز لتحويل الباقات (على 443 TLS أو 80 WS)"
    },
    {
      id: "TROJAN",
      badge: "تمويه HTTPS طبيعي",
      color: "accent",
      name: "Trojan / Trojan-WS",
      ports: "443 • 8443 • 2083",
      bestFor: "الشبكات الجامعية والواي فاي التي لا تسمح إلا بحركة HTTPS القياسية",
      specs: "يبدو من الخارج كأنه متصفح يفتح موقع HTTPS عادياً تماماً، ويستخدم كلمة مرور مشفّرة داخل أول حزمة TLS.",
      example: "مثال عملي: ممتاز في شبكات الجامعات والفنادق؛ اختر «Trojan» + بورت «443» للتصفح السريع والمستقر.",
      bundleCompat: "✅ متوافق مع الباقات إذا كان يعمل بنقل WS أو gRPC"
    },
    {
      id: "HYSTERIA2",
      badge: "أسرع بروتوكول (UDP/QUIC)",
      color: "amber",
      name: "Hysteria2 (sing-box / QUIC)",
      ports: "443 (UDP) • بورتات UDP عالية (10000–60000)",
      bestFor: "الألعاب الأونلاين + البث 4K + الشبكات الضعيفة ذات فقدان الحزم العالي (Packet Loss)",
      specs: "يعمل فوق UDP/QUIC مع خوارزمية Brutal Congestion Control التي تضاعف السرعة حتى على الشبكات المزدحمة.",
      example: "مثال عملي: على شبكة Wi-Fi أو 4G تفتح UDP:443، اختر فلتر «Hysteria2» لتحصل على أعلى سرعة تحميل ممكنة.",
      bundleCompat: "⚠️ يتوقف إذا كانت الشبكة تحظر UDP:443 (افحصه أولاً من رادار DPI)"
    },
    {
      id: "SHADOWSOCKS",
      badge: "خفيف وسريع جداً",
      color: "muted",
      name: "Shadowsocks (AEAD / 2022)",
      ports: "مختلفة (443 • 8388 • 10000+)",
      bestFor: "الاتصالات السريعة البسيطة على الشبكات المفتوحة قليلة التقييد",
      specs: "بروكسي SOCKS5 مشفّر بخوارزميات حديثة (AES-256-GCM / ChaCha20-Poly1305) بأقل حمل على البطارية.",
      example: "مثال عملي: مثالي للشبكات المنزلية السريعة التي لا تفرض فحص SNI صارم.",
      bundleCompat: "❌ غير مناسب لحقن SNI لتحويل باقات الفيديو"
    }
  ],
  ports: [
    { port: "443", title: "المنفذ الذهبي (HTTPS / TLS)", usage: "مفتوح على 99% من شبكات العالم وباقات الفيديو (YouTube/TikTok/Social). الأفضل لـ VLESS-WS-TLS و Trojan و REALITY." },
    { port: "80", title: "منفذ الويب القياسي (HTTP / WS)", usage: "ممتاز لحقن HTTP Host (بدون مصافحة TLS) مع VMess-WS أو VLESS-WS عندما يرفض مزود الخدمة تعديل SNI على 443." },
    { port: "8080 / 8880", title: "منافذ HTTP البديلة (Cloudflare)", usage: "مفتوحة على شبكات CDN مثل Cloudflare بدون TLS، وغالباً تكون أقل ازدحاماً من بورت 80." },
    { port: "8443 / 2053 / 2083 / 2087 / 2096", title: "منافذ HTTPS/TLS البديلة (Cloudflare TLS)", usage: "تعمل بـ TLS كامل مثل 443 تماماً، ويفضّلها الطلاب لتفادي الزحام أو التقييد على بورت 443." }
  ],
  transports: [
    { name: "WebSocket (WS)", desc: "الأشهر لتحويل الباقات والعمل خلف شبكات CDN (مثل Cloudflare) لأنه يسمح بتمرير Host Header وSNI بحرية كاملة." },
    { name: "XHTTP / SplitHTTP", desc: "جيل حديث من النقل في Xray-core يفصل الرفع عن التحميل في طلبات HTTP منفصلة لتخطي أنظمة DPI المتقدمة." },
    { name: "HTTPUpgrade", desc: "أسرع وأخف من WebSocket التقليدي (بدون تغليف إطارات WS المتكرر) ويعمل بفعالية عالية خلف CDN." },
    { name: "gRPC", desc: "يعمل فوق HTTP/2 مع تعدد الإرسال (Multiplexing) لتقليل زمن الاستجابة وفتح عدة اتصالات داخل قناة واحدة." }
  ]
};
