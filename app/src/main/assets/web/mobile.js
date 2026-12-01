let S = null;
let selectedPkg = "video";
let srvViewFilter = "online";
let cfgDirty = false;
let toastT = null;
let selectedScanProtos = new Set(["ALL"]);
let selectedScanPorts = new Set(["ALL"]);

const $ = (id) => document.getElementById(id);
function esc(s) { return String(s == null ? "" : s).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;"); }
function fmtBps(b) { if (!b || b < 1024) return `${b || 0} B/s`; if (b < 1048576) return `${(b / 1024).toFixed(1)} KB/s`; return `${(b / 1048576).toFixed(2)} MB/s`; }
function fmtBytes(b) { if (!b || b < 1048576) return `${((b || 0) / 1024).toFixed(0)} KB`; return `${(b / 1048576).toFixed(1)} MB`; }
function toast(msg) { const t = $("toastEl"); t.textContent = msg; t.classList.remove("hidden"); clearTimeout(toastT); toastT = setTimeout(() => t.classList.add("hidden"), 2800); }
async function post(url, body = {}) {
  try {
    const r = await fetch(url, { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body) });
    return await r.json();
  } catch { return { ok: false, message: "خطأ اتصال بالمحرك المحلي" }; }
}

// Theme & Beginner/Pro Level
function applyTheme(th) { document.documentElement.setAttribute("data-theme", th); $("themeBtn").textContent = th === "light" ? "🌙" : "☀️"; try { localStorage.setItem("hr_vpn_theme", th); } catch {} }
applyTheme((() => { try { return localStorage.getItem("hr_vpn_theme") || "dark"; } catch { return "dark"; } })());
$("themeBtn").addEventListener("click", () => applyTheme(document.documentElement.getAttribute("data-theme") === "light" ? "dark" : "light"));

function applyLevel(lv) { document.documentElement.setAttribute("data-level", lv); $("levelBtn").textContent = lv === "beginner" ? "🟢" : "🔥"; if (lv === "beginner") switchTab("home"); try { localStorage.setItem("hr_vpn_lvl", lv); } catch {} }
applyLevel((() => { try { return localStorage.getItem("hr_vpn_lvl") || "pro"; } catch { return "pro"; } })());
$("levelBtn").addEventListener("click", () => {
  const nxt = document.documentElement.getAttribute("data-level") === "beginner" ? "pro" : "beginner";
  applyLevel(nxt);
  toast(nxt === "beginner" ? "🟢 وضع المبتدئ: شاشة مبسطة" : "🔥 وضع المحترف والطلاب: جميع الأدوات");
});

function switchTab(k) {
  document.querySelectorAll(".bnav-btn").forEach((b) => b.classList.toggle("active", b.dataset.mtab === k));
  ["home", "servers", "academy", "hosts", "settings"].forEach((t) => {
    $("tab" + t.charAt(0).toUpperCase() + t.slice(1)).classList.toggle("hidden", t !== k);
  });
  $("mMain").scrollTop = 0;
}
document.querySelectorAll(".bnav-btn").forEach((b) => b.addEventListener("click", () => switchTab(b.dataset.mtab)));
$("homeGoAcademyBtn").addEventListener("click", () => switchTab("academy"));

// Render Student Protocol, Port & Transport Academy (with 1-Click Scan button!)
function renderAcademyStatic() {
  const ac = window.HOSAM_ACADEMY;
  if (!ac) return;
  const pBox = $("academyProtocolsBox"); pBox.innerHTML = "";
  ac.protocols.forEach((p) => {
    const d = document.createElement("div"); d.className = "acad-card";
    d.innerHTML = `
      <h4><span>${esc(p.name)}</span><span class="m-chip ok-chip">${esc(p.badge)}</span></h4>
      <p><b>🔌 البورتات:</b> <span dir="ltr">${esc(p.ports)}</span></p>
      <p><b>🎯 أفضل استخدام:</b> ${esc(p.bestFor)}</p>
      <p><b>⚙️ الخصائص:</b> ${esc(p.specs)}</p>
      <p><b>📦 توافق تحويل الباقات:</b> ${esc(p.bundleCompat)}</p>
      <div class="acad-ex">${esc(p.example)}</div>
      <button class="m-btn cyan sm ac-scan-btn" style="margin-top:4px;">🔎 فحص سيرفرات ${esc(p.id)} الآن!</button>`;
    d.querySelector(".ac-scan-btn").addEventListener("click", () => {
      selectedScanProtos = new Set([p.id]);
      selectedScanPorts = new Set(["ALL"]);
      syncScanFilterChips();
      switchTab("servers");
      toast(`🔎 تم ضبط الفلتر على ${p.id} — جاري بدء الفحص السريع!`);
      triggerHunt(true);
    });
    pBox.appendChild(d);
  });

  const ptBox = $("academyPortsBox"); ptBox.innerHTML = "";
  ac.ports.forEach((pt) => {
    ptBox.innerHTML += `<div class="acad-card"><h4><span>🔌 بورت ${esc(pt.port)} — ${esc(pt.title)}</span></h4><p>${esc(pt.usage)}</p></div>`;
  });

  const trBox = $("academyTransportsBox"); trBox.innerHTML = "";
  ac.transports.forEach((tr) => {
    trBox.innerHTML += `<div class="acad-card"><h4><span>🚚 ${esc(tr.name)}</span></h4><p>${esc(tr.desc)}</p></div>`;
  });
}

// Pre-scan Protocol & Port Multi-Select Chips
function syncScanFilterChips() {
  document.querySelectorAll(".sp-chip").forEach((b) => b.classList.toggle("active", selectedScanProtos.has(b.dataset.proto)));
  document.querySelectorAll(".sport-chip").forEach((b) => b.classList.toggle("active", selectedScanPorts.has(b.dataset.port)));
}
document.querySelectorAll(".sp-chip").forEach((b) => {
  b.addEventListener("click", () => {
    const p = b.dataset.proto;
    if (p === "ALL") { selectedScanProtos = new Set(["ALL"]); }
    else {
      selectedScanProtos.delete("ALL");
      if (selectedScanProtos.has(p)) selectedScanProtos.delete(p); else selectedScanProtos.add(p);
      if (selectedScanProtos.size === 0) selectedScanProtos.add("ALL");
    }
    syncScanFilterChips();
  });
});
document.querySelectorAll(".sport-chip").forEach((b) => {
  b.addEventListener("click", () => {
    const pt = b.dataset.port;
    if (pt === "ALL") { selectedScanPorts = new Set(["ALL"]); }
    else {
      selectedScanPorts.delete("ALL");
      if (selectedScanPorts.has(pt)) selectedScanPorts.delete(pt); else selectedScanPorts.add(pt);
      if (selectedScanPorts.size === 0) selectedScanPorts.add("ALL");
    }
    syncScanFilterChips();
  });
});

// Package Pills
document.querySelectorAll(".pkg-pill").forEach((b) => {
  b.addEventListener("click", () => {
    document.querySelectorAll(".pkg-pill").forEach((x) => x.classList.remove("active"));
    b.classList.add("active");
    selectedPkg = b.dataset.pkg;
    $("customPkgHostBox").classList.toggle("hidden", selectedPkg !== "custom");
  });
});

// Render Live State from Kotlin Engine
function renderState() {
  if (!S) return;
  const c = S.config || {};
  const conn = S.connection || {};
  const net = S.network || {};
  const tel = S.telemetry || {};
  const qg = S.quotaGuard || {};
  const bat = S.battery || {};

  // Lockdown Alert Banner (Bundle Exhausted Kill-Switch!)
  const locked = Boolean(S.lockedDown);
  $("lockdownBanner").classList.toggle("hidden", !locked);
  if (locked) $("lockdownMsgTxt").textContent = S.lockdownReason || "تم إيقاف الإنترنت لحماية رصيدك الأساسي!";

  // Header & Network
  $("hdrNetMini").textContent = `${net.carrierAr || "شبكة"} • ${net.netType || ""}`;
  $("netCarrier").textContent = net.carrierAr || "--";
  $("netType").textContent = net.netType || "--";
  $("netDns").textContent = net.dnsJoined || "--";
  $("netMtu").textContent = net.vpnMtu || 1400;
  $("battChip").textContent = `🔋 ${bat.percent || "--"}% • ${bat.modeLabel || ""}`;

  // Power Orb & Connection State
  const isConn = Boolean(S.vpnActive) && conn.status === "connected";
  const isConnecting = conn.status === "connecting";
  $("orbCard").classList.toggle("connected", isConn);
  $("orbCard").classList.toggle("locked", locked);
  $("connPill").textContent = locked ? "🛑 قفل الحماية" : (isConn ? "🟢 متصل" : (isConnecting ? "⏳ جاري الاتصال..." : "غير متصل"));
  $("connPill").className = `pill-st ${locked ? "err-pill" : (isConn ? "ok-pill" : "")}`;
  $("bundleLockPill").textContent = (c.enabled && c.strictBundleLock) ? `🛡️ قفل الباقة (${c.sni || "SNI"})` : "🌐 وضع عام";
  $("orbActionTxt").textContent = locked ? "فك القفل" : (isConn ? "قطع الاتصال" : (isConnecting ? "جاري الربط..." : "اتصال ذكي"));
  $("orbExitIp").textContent = locked ? "الإنترنت متوقف بأمان 🛑" : (isConn ? `${conn.exitIp || "متصل"} (${conn.exitCountry || "UN"})` : "اتصال مباشر");
  $("orbSubTxt").textContent = conn.message || "جاهز للاتصال";
  $("spDown").textContent = fmtBps(tel.rxBps);
  $("spUp").textContent = fmtBps(tel.txBps);
  $("spSess").textContent = fmtBytes((tel.sessRx || 0) + (tel.sessTx || 0));

  // Post-Connection Smart Quick-Switch Bar (Visible when connected OR when compatible online servers exist!)
  const compatCount = S.compatibleOnlineCount || 0;
  $("activeSwitchBar").classList.toggle("hidden", !isConn && !isConnecting && compatCount === 0);
  $("compatCountLbl").textContent = `${compatCount} سيرفر متوافق مع وضعك`;

  // Populate Compatible Countries dropdown only when changed
  const countries = S.compatibleCountries || [];
  const cSig = countries.map((x) => `${x.code}:${x.count}`).join(",");
  const selC = $("switchCountrySel");
  if (selC.dataset.sig !== cSig) {
    selC.dataset.sig = cSig;
    const prev = selC.value;
    selC.innerHTML = `<option value="">🌍 تبديل الدولة (${countries.length} متاحة)...</option>`;
    countries.forEach((ct) => {
      selC.innerHTML += `<option value="${esc(ct.code)}">${esc(ct.code)} (${ct.count} سيرفر • ${ct.bestPing}ms)</option>`;
    });
    if (prev) selC.value = prev;
  }

  // Quota Guard Card
  $("qUsedTxt").textContent = `${qg.usedMb || 0} MB`;
  $("qLimitTxt").textContent = `${qg.limitMb || 500} MB`;
  $("qSavedTxt").textContent = `وفّرت ${qg.savedMb || 0} MB • ${qg.burnMbPerMin || 0} MB/د`;
  $("quotaProgFill").style.width = `${qg.pctUsed || 0}%`;
  $("quotaGuardCard").classList.toggle("warn-state", Boolean(qg.warn80 || qg.alert || locked));

  // Package Bypass Progress & Results
  const pb = S.packageBypass || {};
  $("pkgProgBox").classList.toggle("hidden", !pb.running);
  if (pb.running) {
    $("pkgStepTxt").textContent = pb.stepTitle || "";
    $("pkgProgFill").style.width = `${Math.round(((pb.step || 1) / (pb.stepTotal || 5)) * 100)}%`;
  }
  $("pkgResultBox").classList.toggle("hidden", !pb.done);
  if (pb.done) {
    $("pkgVerdictTxt").textContent = pb.verdict || "";
    $("pkgSciNote").textContent = pb.scienceNote || "";
    const tl = $("pkgTestsList"); tl.innerHTML = "";
    (pb.tests || []).forEach((t) => {
      tl.innerHTML += `<div class="node-card ${t.ok ? "online" : ""}"><div class="nc-top"><strong>${t.ok ? "✅" : "⚠️"} ${esc(t.name)}</strong></div><div class="m-muted">${esc(t.detail)}</div></div>`;
    });
  }

  // Verified Quick Hosts Grid
  const qh = S.quickHosts || [];
  const activeSni = c.enabled ? (c.sni || "") : "";
  $("activeSniMiniChip").textContent = activeSni ? `SNI: ${activeSni}` : "بدون حقن";
  const qgBox = $("quickHostsGrid");
  if (qgBox.dataset.sni !== activeSni || qgBox.children.length === 0) {
    qgBox.dataset.sni = activeSni;
    qgBox.innerHTML = "";
    qh.forEach((h) => {
      const btn = document.createElement("button");
      btn.className = `qh-btn ${activeSni === h.host ? "active-qh" : ""}`;
      btn.innerHTML = `<strong>${esc(h.host)}</strong><span>${esc(h.label)}</span><small>${esc(h.tag)}</small>`;
      btn.addEventListener("click", async () => {
        await post("/api/save_config", { enabled: true, sni: h.host, host: "", copySniToHost: true, strictBundleLock: true, blockIpv6Leak: true, forceHttp1Alpn: true });
        cfgDirty = false;
        toast(`✅ تم تعيين الهوست الموثّق: ${h.host} وتفعيل قفل حماية الرصيد!`);
        poll();
      });
      qgBox.appendChild(btn);
    });
  }

  // Config inputs sync
  if (!cfgDirty) {
    $("chkAutoKillQuota").checked = c.autoKillOnQuota !== false;
    $("chkBundleDropGuard").checked = c.bundleDropGuard !== false;
    $("chkBlockIpv6").checked = c.blockIpv6Leak !== false;
    $("chkStrictBundle").checked = c.strictBundleLock !== false;
    $("sniModeChip").textContent = c.enabled ? `💉 حقن (${c.sni || "-"})` : "🟢 الوضع الأصلي";
    $("modeNativeBtn").classList.toggle("active", !c.enabled);
    $("modeInjectBtn").classList.toggle("active", Boolean(c.enabled));
    $("cfgSni").value = c.sni || "";
    $("cfgHost").value = c.host || "";
    $("cfgCdnIp").value = c.cdnIp || "";
    $("cfgDns1").value = c.dns1 || "1.1.1.1";
    $("cfgQuotaLimit").value = c.quotaLimitMb || 500;
    $("cfgFragment").checked = Boolean(c.fragment);
    $("cfgNoise").checked = Boolean(c.dpiNoise);
    $("cfgHttp1Alpn").checked = c.forceHttp1Alpn !== false;
    $("cfgDirectIp").checked = c.zeroBalanceDirectIp !== false;
    $("cfgAdBlock").checked = c.adBlockEnabled !== false;
    $("cfgBgBlock").checked = c.blockBackgroundHogs !== false;
    $("cfgBlockQuic").checked = c.blockQuicToSaveData !== false;
  }

  // Server Scan Status & Servers List
  const sc = S.scan || {};
  $("stopHuntBtn").classList.toggle("hidden", !sc.running);
  $("scanPhaseTxt").textContent = sc.phase || "جاهز";
  $("scanNumTxt").textContent = `${sc.current || 0}/${sc.total || 0} (شغال: ${sc.found || 0})`;
  const scPct = sc.total > 0 ? Math.round((sc.current / sc.total) * 100) : (sc.running ? 15 : 0);
  $("scanProgFill").style.width = `${scPct}%`;

  const nodes = S.v2nodes || [];
  const onlineCnt = nodes.filter((n) => n.status === "online").length;
  $("srvOnlineCountChip").textContent = `${onlineCnt} شغال من ${nodes.length}`;
  renderServersList(nodes, conn.nodeId || "");

  // DPI Radar, AI Chat, Hosts & Logs
  const dpi = S.dpiRadar || {};
  if (dpi.summary) $("dpiSummaryTxt").textContent = dpi.summary;
  const dpiList = $("dpiTestsList"); dpiList.innerHTML = "";
  (dpi.tests || []).forEach((t) => {
    dpiList.innerHTML += `<div class="node-card ${t.ok ? "online" : ""}"><strong>${t.ok ? "✅" : "⚠️"} ${esc(t.name)}</strong><div class="m-muted">${esc(t.detail)}</div></div>`;
  });

  const chat = S.aiChat || [];
  if ($("aiChatBox").dataset.len !== String(chat.length)) {
    $("aiChatBox").dataset.len = String(chat.length);
    $("aiChatBox").innerHTML = chat.map((m) => `<div class="cmsg ${m.role === "user" ? "user" : "ai"}">${esc(m.text)}</div>`).join("");
    $("aiChatBox").scrollTop = $("aiChatBox").scrollHeight;
  }

  const hs = S.hostScan || {};
  $("stopHostScanBtn").classList.toggle("hidden", !hs.running);
  $("hostScanPhaseTxt").textContent = hs.phase || "جاهز";
  renderHostsResults(hs.results || []);

  if (S.dnsScan && S.dnsScan.results) {
    $("dnsResList").innerHTML = S.dnsScan.results.map((d) => `<div class="node-card online"><div class="nc-top"><strong>${esc(d.name)} (${esc(d.ip)})</strong><span class="m-chip ok-chip">${d.bestMs < 9000 ? d.bestMs + "ms" : "✕"}</span></div><div class="m-muted">UDP:${d.udpMs > 0 ? d.udpMs + "ms" : "✕"} | TCP:${d.tcpMs > 0 ? d.tcpMs + "ms" : "✕"} | DoH:${d.dohMs > 0 ? d.dohMs + "ms" : "✕"}</div></div>`).join("");
  }
  if (S.cdnScan && S.cdnScan.results) {
    $("cdnResList").innerHTML = S.cdnScan.results.map((x) => `<div class="node-card online"><div class="nc-top"><strong dir="ltr">${esc(x.ip)}:${x.port}</strong><button class="m-btn emerald sm" onclick="useCdnIp('${esc(x.ip)}')">اعتماد (${x.ms}ms)</button></div></div>`).join("");
  }
  if (S.logs) $("logsBox").textContent = S.logs.join("\n");
}

function renderServersList(nodes, activeId) {
  let list = nodes.slice();
  if (srvViewFilter === "online") list = list.filter((n) => n.status === "online");
  else if (srvViewFilter === "bundle") list = list.filter((n) => n.bundleCompat && n.status === "online");
  else if (srvViewFilter === "fav") list = list.filter((n) => n.favorite);
  list.sort((a, b) => (a.status === "online" ? 0 : 1) - (b.status === "online" ? 0 : 1) || (a.latency || 9999) - (b.latency || 9999));

  const box = $("serversListBox");
  const sig = `${srvViewFilter}_${activeId}_${list.length}_${list.slice(0, 6).map((x) => x.id + x.latency + x.favorite).join(",")}`;
  if (box.dataset.sig === sig) return;
  box.dataset.sig = sig;
  box.innerHTML = "";
  if (list.length === 0) {
    box.innerHTML = `<div class="m-card"><div class="m-muted" style="text-align:center;">لا توجد خوادم في هذا التصنيف بعد — اختر البروتوكول والبورت واضغط «🚀 جلب وفحص بالمواصفات»!</div></div>`;
    return;
  }
  list.slice(0, 80).forEach((nd) => {
    const div = document.createElement("div");
    div.className = `node-card ${nd.status === "online" ? "online" : ""} ${nd.id === activeId ? "active-node" : ""}`;
    div.innerHTML = `
      <div class="nc-top">
        <span class="nc-proto">${esc(nd.protocol)} • ${esc(nd.network)}:${nd.port} • ${esc(nd.security)}</span>
        ${nd.bundleCompat ? `<span class="nc-bundle-tag">🎯 متوافق مع الباقات</span>` : ""}
        <span class="m-chip ${nd.status === "online" ? "ok-chip" : ""}">${nd.status === "online" ? `${nd.country || "UN"} • ${nd.latency}ms` : nd.status}</span>
      </div>
      <div class="nc-host">${esc(nd.host)}:${nd.port}</div>
      <div class="nc-acts">
        <button class="m-btn emerald sm bn-conn">⚡ اتصال</button>
        <button class="m-btn outline sm bn-test">فحص</button>
        <button class="m-btn outline sm bn-edit">تعديل</button>
        <button class="m-btn outline sm bn-fav">${nd.favorite ? "⭐" : "☆"}</button>
      </div>`;
    div.querySelector(".bn-conn").addEventListener("click", async () => { await post("/api/connect", { id: nd.id }); toast("⚡ جاري الاتصال بالخادم..."); poll(); });
    div.querySelector(".bn-test").addEventListener("click", async () => { toast("⏳ جاري فحص الخادم..."); const r = await post("/api/test_single", { id: nd.id }); toast(r.message || "تم"); poll(); });
    div.querySelector(".bn-edit").addEventListener("click", () => openEditModal(nd));
    div.querySelector(".bn-fav").addEventListener("click", async () => { await post("/api/toggle_fav", { id: nd.id }); poll(); });
    box.appendChild(div);
  });
}

function renderHostsResults(list) {
  const box = $("hostsResList");
  const sig = `${list.length}_${list[0]?.hostname || ""}`;
  if (box.dataset.sig === sig) return;
  box.dataset.sig = sig;
  box.innerHTML = "";
  list.slice(0, 50).forEach((h) => {
    const d = document.createElement("div"); d.className = "node-card online";
    d.innerHTML = `<div class="nc-top"><strong dir="ltr" style="color:var(--cyan);">${esc(h.hostname)}</strong><span class="m-chip ok-chip">${esc(h.status)} (${h.bestMs}ms)</span></div>
      <div class="nc-acts"><button class="m-btn emerald sm bh-use">💉 اعتماد كـ SNI/Host</button></div>`;
    d.querySelector(".bh-use").addEventListener("click", async () => {
      await post("/api/save_config", { enabled: true, sni: h.hostname, host: "", copySniToHost: true, strictBundleLock: true });
      cfgDirty = false; toast(`✅ تم اعتماد ${h.hostname} كـ SNI للباقة!`); poll();
    });
    box.appendChild(d);
  });
}

window.useCdnIp = async function(ip) {
  await post("/api/save_config", { enabled: true, cdnIp: ip });
  cfgDirty = false; toast(`☁️ تم تعيين Clean IP: ${ip}`); poll();
};

function openEditModal(nd) {
  $("edId").value = nd.id; $("edHost").value = nd.host || ""; $("edPort").value = nd.port || 443;
  $("edSni").value = nd.sni || ""; $("edWsHost").value = nd.wsHost || ""; $("edPath").value = nd.path || "/";
  $("editModal").classList.remove("hidden");
}
$("closeEditBtn").addEventListener("click", () => $("editModal").classList.add("hidden"));
$("saveEditBtn").addEventListener("click", async () => {
  const r = await post("/api/update_node", {
    id: $("edId").value, host: $("edHost").value, port: parseInt($("edPort").value, 10) || 443,
    sni: $("edSni").value, wsHost: $("edWsHost").value, path: $("edPath").value
  });
  $("editModal").classList.add("hidden"); toast(r.message || "تم الحفظ"); poll();
});

// Event Bindings
$("mainPowerOrb").addEventListener("click", async () => {
  if (S?.lockedDown) { await post("/api/release_lockdown"); toast("🔓 تم فك قفل الحماية"); poll(); return; }
  if (S?.vpnActive) { await post("/api/disconnect"); toast("تم قطع الاتصال"); poll(); return; }
  await post("/api/smart_connect"); toast("🚀 جاري الاتصال بأسرع سيرفر متوافق..."); poll();
});
$("releaseLockdownBtn").addEventListener("click", async () => { await post("/api/release_lockdown"); toast("🔓 تم فك قفل الحماية وإغلاق النفق"); poll(); });
$("extendQuotaBtn").addEventListener("click", async () => { const r = await post("/api/extend_quota", { addMb: 250 }); toast(r.message || "تم التمديد"); poll(); });

$("switchFastestBtn").addEventListener("click", async () => {
  const r = await post("/api/switch_fastest"); toast(r.message || "جاري التبديل..."); poll();
});
$("switchCountryBtn").addEventListener("click", async () => {
  const cc = $("switchCountrySel").value;
  if (!cc) { toast("اختر دولة من القائمة أولاً"); return; }
  const r = await post("/api/switch_country", { country: cc }); toast(r.message || "جاري تبديل الدولة..."); poll();
});
$("homeFailoverBtn").addEventListener("click", async () => { await post("/api/connect_failover"); toast("⚡ جاري تشغيل التبديل الصامت (4 خوادم متوافقة)..."); poll(); });

// Quota Guard Instant Controls
document.querySelectorAll(".q-preset").forEach((b) => {
  b.addEventListener("click", async () => {
    const mb = parseInt(b.dataset.mb, 10) || 500;
    await post("/api/save_config", { quotaLimitMb: mb });
    cfgDirty = false; toast(`🛡️ تم ضبط حد حماية الباقة على ${mb} MB ✅`); poll();
  });
});
[["chkAutoKillQuota", "autoKillOnQuota"], ["chkBundleDropGuard", "bundleDropGuard"], ["chkBlockIpv6", "blockIpv6Leak"], ["chkStrictBundle", "strictBundleLock"]].forEach(([id, key]) => {
  $(id).addEventListener("change", async (e) => {
    await post("/api/save_config", { [key]: e.target.checked });
    toast("💾 تم تحديث إعدادات حماية الرصيد ✅"); poll();
  });
});

// Package Bypass Runner
$("runPkgBypassBtn").addEventListener("click", async () => {
  await post("/api/run_package_bypass", { packageKey: selectedPkg, customHost: $("customPkgHostInp").value.trim(), autoConnect: true });
  toast("🎯 جاري تحويل الباقة وتفعيل قفل منع سحب الرصيد..."); poll();
});
$("prepPkgBypassBtn").addEventListener("click", async () => {
  await post("/api/run_package_bypass", { packageKey: selectedPkg, customHost: $("customPkgHostInp").value.trim(), autoConnect: false });
  toast("🔍 جاري فحص وتجهيز الباقة..."); poll();
});

// SNI / DPI Manual Save
$("modeNativeBtn").addEventListener("click", () => { $("modeNativeBtn").classList.add("active"); $("modeInjectBtn").classList.remove("active"); cfgDirty = true; });
$("modeInjectBtn").addEventListener("click", () => { $("modeInjectBtn").classList.add("active"); $("modeNativeBtn").classList.remove("active"); cfgDirty = true; });
document.querySelectorAll("#sniDrawerBody input").forEach((el) => el.addEventListener("change", () => (cfgDirty = true)));
$("saveSniCfgBtn").addEventListener("click", async () => {
  await post("/api/save_config", {
    enabled: $("modeInjectBtn").classList.contains("active"),
    sni: $("cfgSni").value.trim(), host: $("cfgHost").value.trim(), cdnIp: $("cfgCdnIp").value.trim(),
    dns1: $("cfgDns1").value.trim() || "1.1.1.1", quotaLimitMb: parseInt($("cfgQuotaLimit").value, 10) || 500,
    fragment: $("cfgFragment").checked, dpiNoise: $("cfgNoise").checked, forceHttp1Alpn: $("cfgHttp1Alpn").checked,
    zeroBalanceDirectIp: $("cfgDirectIp").checked, adBlockEnabled: $("cfgAdBlock").checked,
    blockBackgroundHogs: $("cfgBgBlock").checked, blockQuicToSaveData: $("cfgBlockQuic").checked
  });
  cfgDirty = false; toast("💾 تم حفظ الإعدادات بنجاح ✅"); poll();
});

// Server Hunt (With Pre-Scan Protocol & Port Filters!)
async function triggerHunt(fetchFirst) {
  await post("/api/hunt_servers", {
    fetchFirst,
    targetWorking: parseInt($("scanTargetSel").value, 10) || 80,
    forceAll: $("chkForceRescan").checked,
    protocols: Array.from(selectedScanProtos),
    ports: Array.from(selectedScanPorts),
    customPort: $("scanCustomPortInp").value.trim()
  });
  toast("🚀 بدأ الفحص السريع بالمواصفات المحددة!");
  poll();
}
$("huntFetchBtn").addEventListener("click", () => triggerHunt(true));
$("huntSavedBtn").addEventListener("click", () => triggerHunt(false));
$("stopHuntBtn").addEventListener("click", async () => { await post("/api/stop_hunt"); toast("تم إيقاف الفحص"); });
$("importUriBtn").addEventListener("click", async () => {
  const txt = $("importUriInp").value.trim(); if (!txt) return;
  const r = await post("/api/import_nodes", { text: txt });
  $("importUriInp").value = ""; toast(`📥 تمت إضافة ${r.added || 0} خادم`); poll();
});
document.querySelectorAll(".sv-flt").forEach((b) => {
  b.addEventListener("click", () => {
    document.querySelectorAll(".sv-flt").forEach((x) => x.classList.remove("active"));
    b.classList.add("active"); srvViewFilter = b.dataset.f;
    if (S) renderServersList(S.v2nodes || [], S.connection?.nodeId || "");
  });
});

// Academy, DPI, AI, Hosts, DNS, CDN, Payload, Split Tunnel
$("runDpiBtn").addEventListener("click", async () => { await post("/api/dpi_radar", { autoApply: true }); toast("📡 جاري فحص تشريح الشبكة..."); poll(); });
async function sendAi(q) { if (!q.trim()) return; $("aiInp").value = ""; await post("/api/ask_ai", { question: q.trim() }); poll(); }
$("aiSendBtn").addEventListener("click", () => sendAi($("aiInp").value));
document.querySelectorAll(".ai-q").forEach((b) => b.addEventListener("click", () => sendAi(b.dataset.q)));

document.querySelectorAll(".h-sub-btn").forEach((b) => {
  b.addEventListener("click", () => {
    document.querySelectorAll(".h-sub-btn").forEach((x) => x.classList.remove("active"));
    b.classList.add("active");
    ["hosts", "dns", "cdn", "payload"].forEach((k) => $("hSub" + k.charAt(0).toUpperCase() + k.slice(1)).classList.toggle("hidden", k !== b.dataset.htab));
  });
});
$("hostModeSel").addEventListener("change", () => $("hostCustomTxt").classList.toggle("hidden", $("hostModeSel").value !== "custom"));
$("startHostScanBtn").addEventListener("click", async () => {
  await post("/api/scan_hosts", { mode: $("hostModeSel").value, maxCount: parseInt($("hostMaxInp").value, 10) || 60, custom: $("hostCustomTxt").value });
  toast("🔎 بدأ فحص الهوستات..."); poll();
});
$("stopHostScanBtn").addEventListener("click", async () => { await post("/api/stop_host_scan"); toast("تم إيقاف الفحص"); });
$("scanDnsBtn").addEventListener("click", async () => { await post("/api/scan_dns"); toast("🛰️ جاري فحص أسرع DNS..."); poll(); });
$("scanCdnBtn").addEventListener("click", async () => { await post("/api/scan_cdn", { provider: $("cdnProvSel").value, port: parseInt($("cdnPortSel").value, 10) || 443 }); toast("☁️ جاري فحص Clean CDN..."); poll(); });
$("buildPlBtn").addEventListener("click", async () => {
  const r = await post("/api/build_payload", { host: $("plHostInp").value, method: $("plMethodSel").value, style: $("plStyleSel").value });
  $("plOutBox").textContent = r.payload || "";
});

$("loadAppsBtn").addEventListener("click", async () => {
  const r = await fetch("/api/installed_apps").then((x) => x.json()).catch(() => ({ apps: [] }));
  const selSet = new Set(S?.config?.splitApps || []);
  const box = $("appsListBox"); box.innerHTML = "";
  (r.apps || []).forEach((a) => {
    box.innerHTML += `<label style="display:flex;gap:8px;align-items:center;padding:4px;"><input type="checkbox" class="app-chk" value="${esc(a.pkg)}" ${selSet.has(a.pkg) ? "checked" : ""} /> <span>${esc(a.name)}</span></label>`;
  });
});
$("saveSplitBtn").addEventListener("click", async () => {
  const apps = Array.from(document.querySelectorAll(".app-chk:checked")).map((c) => c.value);
  await post("/api/save_config", { splitMode: $("splitModeSel").value, splitApps: apps });
  toast(`💾 تم حفظ ${apps.length} تطبيق في تقسيم النفق ✅`);
});

async function poll() {
  try { S = await fetch("/api/state", { cache: "no-store" }).then((r) => r.json()); renderState(); } catch {}
}

renderAcademyStatic();
poll();
setInterval(poll, 1600);
