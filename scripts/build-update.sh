#!/usr/bin/env bash
# Build locally with the owner's persistent test key. Only publish a verified update.
set -euo pipefail
cd "$(dirname "$0")/.."
previous=${1:?Usage: scripts/build-update.sh previous.apk}
[[ -f "$previous" ]] || { echo "Previous APK not found" >&2; exit 1; }
: "${AUREDIAL_KEYSTORE:?Persistent signing key required}"
: "${AUREDIAL_STORE_PASSWORD:?Missing store password}"
: "${AUREDIAL_KEY_ALIAS:?Missing key alias}"
: "${AUREDIAL_KEY_PASSWORD:?Missing key password}"
tools="${ANDROID_HOME:?Android SDK required}/build-tools/35.0.0"

certificate() {
    "$tools/apksigner" verify --print-certs "$1" |
        awk '/^Signer #[0-9]+ certificate SHA-256 digest:/ {print $NF}'
}

version_code() {
    "$tools/aapt" dump badging "$1" |
        sed -n "s/^package: name='dev[.]auredial[.]app' versionCode='\\([0-9]*\\)'.*/\\1/p"
}

old_cert=$(certificate "$previous")
old_code=$(version_code "$previous")
[[ "$old_cert" =~ ^[[:xdigit:]]{64}$ && "$old_code" =~ ^[0-9]+$ ]] ||
    { echo "Expected a signed AureDial APK with one signer" >&2; exit 1; }

gradle :domain:test :app:lintDebug :app:assembleDebug
next=app/build/outputs/apk/debug/app-debug.apk
new_cert=$(certificate "$next")
new_code=$(version_code "$next")
[[ "$old_cert" == "$new_cert" ]] ||
    { echo "Different signing certificate. Keep the existing installation." >&2; exit 1; }
[[ "$new_code" =~ ^[0-9]+$ && "$new_code" -gt "$old_code" ]] ||
    { echo "Package mismatch or versionCode did not increase" >&2; exit 1; }
destination="app/build/outputs/Zvonki-update-$new_code.apk"
cp "$next" "$destination"
echo "Verified update $old_code -> $new_code: $destination"
