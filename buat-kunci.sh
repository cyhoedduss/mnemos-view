#!/usr/bin/env bash
# Jalankan SEKALI. Kunci disimpan di luar repo; cadangkan folder ini.
set -eu
command -v openssl >/dev/null || pkg install -y openssl-tool
D="$HOME/.local/share/mnemos-view"
[ -e "$D/key.p12" ] && { echo "Kunci sudah ada di $D, tidak ditimpa."; exit 1; }
umask 077
mkdir -p "$D"
openssl rand -hex 24 | tr -d '\n' > "$D/pass.txt"
openssl req -x509 -newkey rsa:3072 -nodes -days 10000 -subj "/CN=MNEMOS View" \
  -keyout "$D/tmp.key" -out "$D/tmp.crt"
openssl pkcs12 -export -name mnemos -inkey "$D/tmp.key" -in "$D/tmp.crt" \
  -out "$D/key.p12" -passout "file:$D/pass.txt"
rm "$D/tmp.key" "$D/tmp.crt"
base64 -w0 "$D/key.p12" | gh secret set KEYSTORE_B64
gh secret set KEYSTORE_PASS < "$D/pass.txt"
echo "Kunci dibuat dan dikirim ke GitHub Secrets."
