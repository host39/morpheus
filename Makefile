.PHONY: help test check contracts setup tools wasm server test-server web test-web audit android android-test watch-test

.DEFAULT_GOAL := help

SERVER_ENV := apps/api/.env.local
WITH_SERVER_ENV := bash scripts/with-env.sh $(SERVER_ENV)
WEB := pnpm --dir apps/web
# The command has to match the version that Cargo.toml pins.
WASM_BINDGEN := $(shell sed -n 's/^wasm-bindgen = "=\(.*\)"/\1/p' Cargo.toml)
# Each test creates its own database on this server.
TEST_DATABASE ?= postgres://postgres:postgres@localhost:5432/postgres

help:
	@echo "Targets:"
	@echo "  test          Run the tests of the Rust crates and the web app"
	@echo "  check         Format, lint and test"
	@echo "  contracts     Generate the TypeScript types of the web app from the Rust ones"
	@echo "  setup         Start a local database and write the settings of the local server"
	@echo "  server        Run the server on port 3000, with the web app if it was built"
	@echo "  test-server   Run the tests that need the local database"
	@echo "  tools         Install what builds the web app's WebAssembly"
	@echo "  wasm          Build the WebAssembly that opens encrypted accounts in the web app"
	@echo "  web           Build the web app"
	@echo "  test-web      Test the built web app in Chrome, while \`make server\` runs"
	@echo "  android       Check and build the Android apps"
	@echo "  android-test  Test the Android apps on an emulator, while \`make server\` runs"
	@echo "  watch-test    Test the watch app on a Wear OS emulator"
	@echo "  audit         Dependency advisories, licenses and sources (needs cargo-deny and the network)"

test:
	cargo test --workspace
	$(WEB) test

check: wasm
	cargo fmt --all
	cargo clippy --workspace --all-targets --all-features -- -D warnings
	cargo clippy -p morpheus-api --all-targets --no-default-features -- -D warnings
	bash scripts/lint-rust-imports.sh
	node scripts/boundaries.mjs
	$(WEB) install --frozen-lockfile
	$(WEB) format
	$(WEB) check
	$(MAKE) --no-print-directory test

contracts:
	rm -rf apps/web/src/generated
	cargo test --quiet -p morpheus-contracts --features typescript export_bindings

setup:
	docker compose up --detach --wait
	test -f $(SERVER_ENV) || { cp apps/api/.env.sample $(SERVER_ENV) && cargo run -q -p morpheus-api -- secrets >> $(SERVER_ENV); }

server:
	$(if $(wildcard apps/web/dist/index.html),WEB_DIR=apps/web/dist) $(WITH_SERVER_ENV) cargo run -p morpheus-api

test-server:
	DATABASE_URL=$(TEST_DATABASE) $(WITH_SERVER_ENV) cargo test --workspace -- --ignored

tools:
	rustup target add wasm32-unknown-unknown
	cargo install wasm-bindgen-cli --version $(WASM_BINDGEN) --locked

wasm:
	sh scripts/build-viewer.sh

web: wasm
	$(WEB) install --frozen-lockfile
	$(WEB) build

test-web:
	$(WEB) test:browser

android:
	cd apps/android && ./gradlew ktfmtFormat lintDebug testDebugUnitTest assembleDebug

# The CI phone runs LullabyHeadphonesTest separately with the emulator console.
android-test:
	adb reverse tcp:3000 tcp:3000
	cd apps/android && ./gradlew --no-parallel connectedDebugAndroidTest -x :wear:connectedDebugAndroidTest \
	  -Pandroid.testInstrumentationRunnerArguments.notClass=com.host39.morpheus.LullabyHeadphonesTest

watch-test:
	cd apps/android && ./gradlew :wear:connectedDebugAndroidTest

audit:
	cargo deny check
	$(WEB) audit --prod
