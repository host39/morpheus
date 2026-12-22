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
