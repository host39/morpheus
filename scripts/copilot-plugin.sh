#!/usr/bin/env bash
# Build the module and repository manifest for Copilot.
set -euo pipefail

folder="$(realpath -m "${1:?Usage: copilot-plugin.sh FOLDER}")"
cd "$(dirname "${BASH_SOURCE[0]}")/.."
mkdir -p "$folder"

# RSAuth's origin binding brings in its server-only token issuer. No OS RNG is
# available here. OPAQUE and the vault use Copilot's random import directly.
CARGO_TARGET_WASM32_UNKNOWN_UNKNOWN_RUSTFLAGS='--cfg getrandom_backend="unsupported"' \
  cargo build --locked --profile plugin --target wasm32-unknown-unknown -p morpheus-copilot
cp "${CARGO_TARGET_DIR:-target}/wasm32-unknown-unknown/plugin/morpheus_copilot.wasm" "$folder/morpheus.wasm"
node apps/copilot/manifest.mjs "$folder"
