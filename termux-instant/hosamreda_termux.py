#!/usr/bin/env python3
"""Hosam Reda VPN v3.0 — Lightweight Termux Quick Host & Protocol Tester"""
import socket, ssl, time

VERIFIED_HOSTS = [
    ("m.youtube.com", 443, "YouTube Video"),
    ("www.youtube.com", 443, "YouTube Main"),
    ("youtubei.googleapis.com", 443, "YouTube API"),
    ("m.tiktok.com", 443, "TikTok Video"),
    ("www.whatsapp.net", 443, "WhatsApp Social"),
    ("m.facebook.com", 443, "Facebook Social"),
    ("www.pubgmobile.com", 443, "PUBG Gaming"),
    ("www.cloudflare.com", 443, "Cloudflare Global CDN"),
    ("cdn.jsdelivr.net", 443, "jsDelivr Global CDN"),
]

def probe_tls(host, port=443, timeout=2.5):
    t0 = time.time()
    try:
        ctx = ssl._create_unverified_context()
        with socket.create_connection((host, port), timeout=timeout) as raw:
            with ctx.wrap_socket(raw, server_hostname=host):
                return int((time.time() - t0) * 1000)
    except Exception:
        return -1

def main():
    print("\n=== Hosam Reda VPN v3.0 — Global Quick Host Probe ===")
    for host, port, label in VERIFIED_HOSTS:
        ms = probe_tls(host, port)
        st = f"OPEN ({ms} ms)" if ms > 0 else "BLOCKED / TIMEOUT"
        print(f"  [{label:22s}] {host:26s}:{port} -> {st}")
    print("\nTip: Build the full Android APK via GitHub Actions (.github/workflows/build-apk.yml) for full TUN + Kill-Switch + Protocol Academy!")

if __name__ == "__main__":
    main()
