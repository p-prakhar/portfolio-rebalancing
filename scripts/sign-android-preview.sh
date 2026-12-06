#!/usr/bin/env bash
set -euo pipefail

: "${PREVIEW_KEYSTORE:?Missing android-preview signing key}"
: "${PREVIEW_STORE_PASSWORD:?Missing android-preview signing password}"
: "${PREVIEW_CERT_SHA256:?Missing expected android-preview certificate fingerprint}"

unsigned="$1"
version=$((100000 + GITHUB_RUN_NUMBER))
apk="portfolio-engine-preview-$version.apk"
tools="${ANDROID_HOME:?Android SDK is required}/build-tools/36.0.0"

umask 077
temp=$(mktemp -d)
trap 'rm -f "$temp/key.p12" "$temp/aligned.apk"; rmdir "$temp"' EXIT
printf '%s' "$PREVIEW_KEYSTORE" | base64 --decode > "$temp/key.p12"
unset PREVIEW_KEYSTORE

"$tools/zipalign" -P 16 -f 4 "$unsigned" "$temp/aligned.apk"
"$tools/apksigner" sign --ks "$temp/key.p12" --ks-type PKCS12 \
  --ks-key-alias android-preview --ks-pass env:PREVIEW_STORE_PASSWORD \
  --out "$apk" "$temp/aligned.apk"
unset PREVIEW_STORE_PASSWORD

certificate=$("$tools/apksigner" verify --print-certs "$apk" |
  awk '/^Signer #[0-9]+ certificate SHA-256 digest: / {print $NF}')
[[ "$certificate" == "$PREVIEW_CERT_SHA256" ]]
badging=$("$tools/aapt" dump badging "$apk")
[[ "$badging" == *"package: name='app.portfolioengine.preview' versionCode='$version'"* ]]
[[ "$badging" == *"native-code: 'arm64-v8a'"* ]]
! grep -Eq "native-code: .*'(x86(_64)?|armeabi-v7a)'" <<< "$badging"
"$tools/zipalign" -c -P 16 4 "$apk"
