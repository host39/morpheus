.PHONY: help test check setup server test-server audit android android-test

.DEFAULT_GOAL := help

SERVER_ENV := apps/api/.env.local
WITH_SERVER_ENV := bash scripts/with-env.sh $(SERVER_ENV)
# Each test creates its own database on this server.
TEST_DATABASE ?= postgres://postgres:postgres@localhost:5432/postgres

help:
	@echo "Targets:"
	@echo "  test          Run the Rust tests"
	@echo "  check         Format, lint and test"
	@echo "  setup         Start a local database and write the settings of the local server"
	@echo "  server        Run the server on port 3000"
	@echo "  test-server   Run the tests that need the local database"
	@echo "  android       Check and build the Android apps"
	@echo "  android-test  Test the Android apps on an emulator, while \`make server\` runs"
	@echo "  audit         Dependency advisories, licenses and sources (needs cargo-deny and the network)"

test:
	cargo test --workspace

check:
	cargo fmt --all
	cargo clippy --workspace --all-targets --all-features -- -D warnings
	cargo clippy -p morpheus-api --all-targets --no-default-features -- -D warnings
	bash scripts/lint-rust-imports.sh
	node scripts/boundaries.mjs
	$(MAKE) --no-print-directory test

setup:
	docker compose up --detach --wait
	test -f $(SERVER_ENV) || { cp apps/api/.env.sample $(SERVER_ENV) && cargo run -q -p morpheus-api -- secrets >> $(SERVER_ENV); }

server:
	$(WITH_SERVER_ENV) cargo run -p morpheus-api

test-server:
	DATABASE_URL=$(TEST_DATABASE) $(WITH_SERVER_ENV) cargo test --workspace -- --ignored

android:
	cd apps/android && ./gradlew ktfmtFormat lintDebug testDebugUnitTest assembleDebug

android-test:
	cd apps/android && ./gradlew --no-parallel connectedDebugAndroidTest

audit:
	cargo deny check
