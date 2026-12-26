#!/usr/bin/env bash
# Verify the same single signing certificate on two APKs, optionally against a DER certificate.
set -euo pipefail

baseline="${1:?Pass the baseline APK}"
candidate="${2:?Pass the APK to compare}"
certificate="${3:-}"
sdk="${ANDROID_HOME:?The Android SDK is needed}"
apksigner="$(find "$sdk/build-tools" -mindepth 2 -maxdepth 2 -type f -name apksigner | sort -V | tail -n 1)"
if [[ ! -x "$apksigner" ]]; then
  echo 'Android build-tools apksigner is required for the signing check.' >&2
  exit 1
fi

apk_signer() {
  local apk="$1" verified digest
  if ! verified="$("$apksigner" verify --print-certs "$apk")"; then
    printf 'Could not verify the APK signature for %s.\n' "$apk" >&2
    return 1
  fi
  digest="$(sed -nE 's/^(Signer #[0-9]+|V[0-9.]+ Signer( #[0-9]+)?):? certificate SHA-256 digest: ([[:xdigit:]]{64})[[:space:]]*$/\3/p' <<< "$verified" | sort -u)"
  if ! [[ "$digest" =~ ^[[:xdigit:]]{64}$ ]]; then
    printf 'No single verified signer SHA-256 digest for %s.\n%s\n' "$apk" "$verified" >&2
    return 1
  fi
  printf '%s\n' "${digest,,}"
}

baseline_signer="$(apk_signer "$baseline")"
candidate_signer="$(apk_signer "$candidate")"
if [[ "$baseline_signer" != "$candidate_signer" ]]; then
  printf 'APK signers differ.\n%s: %s\n%s: %s\n' \
    "$baseline" "$baseline_signer" "$candidate" "$candidate_signer" >&2
  exit 1
fi

if [[ -n "$certificate" ]]; then
  expected="$(sha256sum "$certificate" | cut -d ' ' -f1)"
  if [[ "$baseline_signer" != "$expected" ]]; then
    printf 'Expected the CI certificate %s, but both APKs used %s.\n' \
      "$expected" "$baseline_signer" >&2
    exit 1
  fi
fi
printf 'Verified APK signer %s on both APKs.\n' "$baseline_signer"
