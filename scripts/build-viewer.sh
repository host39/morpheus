#!/bin/sh
# Builds packages/viewer to WebAssembly for the web app, into apps/web/wasm. The wasm-bindgen
# command has to be exactly the version in Cargo.toml (`make tools`).
set -eu

cd "$(dirname "$0")/.."

# wasm-bindgen reads a section that `strip = true` would remove.
CARGO_PROFILE_RELEASE_STRIP=false cargo build --locked --release --package morpheus-viewer \
  --target wasm32-unknown-unknown
wasm-bindgen --target web --out-dir apps/web/wasm --out-name viewer \
  "${CARGO_TARGET_DIR:-target}/wasm32-unknown-unknown/release/morpheus_viewer.wasm"

# Use the official vault bindings and ADR-030 storage from the same commit as the Rust dependency.
# Building the checkout with its own lockfile keeps its Wasm dependencies pinned as well.
rev="$(sed -n '/^rsauth = /s/.*rev = "\([0-9a-f]*\)".*/\1/p' Cargo.toml)"
short_rev="$(printf '%s' "$rev" | cut -c1-7)"
set -- "${CARGO_HOME:-$HOME/.cargo}"/git/checkouts/rsauth-*/"$short_rev"
if [ "$#" -ne 1 ] || [ ! -f "$1/crates/rsauth-vault-wasm/Cargo.toml" ]; then
  printf '%s\n' "No unique RSAuth checkout found for $rev." >&2
  exit 1
fi
upstream="$1"
target="${CARGO_TARGET_DIR:-target}"
case "$target" in
  /*) ;;
  *) target="$(pwd)/$target" ;;
esac
CARGO_PROFILE_RELEASE_STRIP=false CARGO_TARGET_DIR="$target" cargo build --locked --release \
  --manifest-path "$upstream/Cargo.toml" --package rsauth-vault-wasm \
  --target wasm32-unknown-unknown
mkdir -p apps/web/wasm/rsauth/ts
cp "$upstream/packages/vault/package.json" apps/web/wasm/rsauth/
cp "$upstream/packages/vault/ts/"*.ts apps/web/wasm/rsauth/ts/
wasm-bindgen --target web --out-dir apps/web/wasm/rsauth/pkg \
  "$target/wasm32-unknown-unknown/release/rsauth_vault_wasm.wasm"
