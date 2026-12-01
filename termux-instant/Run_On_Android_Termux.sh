#!/data/data/com.termux/files/usr/bin/bash
set -e
echo "=============================================="
echo "  Hosam Reda VPN v3.0 — Termux Quick Runner"
echo "=============================================="
pkg update -y >/dev/null 2>&1 || true
pkg install -y python >/dev/null 2>&1 || true
python3 "$(dirname "$0")/hosamreda_termux.py"
