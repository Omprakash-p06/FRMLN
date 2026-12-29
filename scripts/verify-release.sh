#!/usr/bin/env bash
set -euo pipefail

# SHA-256 of the Android release certificate. Change only on reviewed key rotation.
expected=8100d899e7ea43a6ff3d477fa6fb0ddcf5fd1fc19f897476a4221f4d1310b6cf
apk=app/build/outputs/apk/release/app-release.apk
aab=app/build/outputs/bundle/release/app-release.aab
signer=$(find "${ANDROID_HOME}/build-tools" -name apksigner.jar | sort -V | tail -n 1)
report=$(java -jar "$signer" verify --verbose --print-certs "$apk")
digest=$(awk '/certificate SHA-256 digest:/ {print $NF}' <<< "$report" | tr -d '\r')
if [[ "$digest" != "$expected" ]]; then
    echo "Unexpected APK signing certificate" >&2
    exit 1
fi

# Trust only the pinned public certificate, never the runner's global CA set.
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
keytool -printcert -rfc -jarfile "$aab" > "$tmp/signer.pem"
openssl x509 -in "$tmp/signer.pem" -outform DER -out "$tmp/signer.der"
if [[ "$(sha256sum "$tmp/signer.der" | cut -d ' ' -f1)" != "$expected" ]]; then
    echo "Unexpected AAB signing certificate" >&2
    exit 1
fi
keytool -importcert -noprompt -alias release -file "$tmp/signer.der" \
    -keystore "$tmp/public.p12" -storetype PKCS12 -storepass changeit
jarsigner -verify -strict -keystore "$tmp/public.p12" -storepass changeit "$aab" release
echo "APK and AAB verified against the release certificate."
