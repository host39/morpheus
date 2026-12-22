.PHONY: help test check audit android android-test

.DEFAULT_GOAL := help

help:
	@echo "Targets:"
	@echo "  test          Run the Rust tests"
	@echo "  check         Format, lint and test"
	@echo "  android       Check and build the Android apps"
	@echo "  android-test  Test the Android apps on a connected phone or emulator"
	@echo "  audit         Dependency advisories, licenses and sources (needs cargo-deny and the network)"

test:
	cargo test --workspace

check:
	cargo fmt --all
	cargo clippy --workspace --all-targets --all-features -- -D warnings
	bash scripts/lint-rust-imports.sh
	$(MAKE) --no-print-directory test

android:
	cd apps/android && ./gradlew ktfmtFormat lintDebug testDebugUnitTest assembleDebug

android-test:
	cd apps/android && ./gradlew --no-parallel connectedDebugAndroidTest

audit:
	cargo deny check
