.PHONY: help test check audit

.DEFAULT_GOAL := help

help:
	@echo "Targets:"
	@echo "  test    Run the Rust tests"
	@echo "  check   Format, lint and test"
	@echo "  audit   Dependency advisories, licenses and sources (needs cargo-deny and the network)"

test:
	cargo test --workspace

check:
	cargo fmt --all
	cargo clippy --workspace --all-targets --all-features -- -D warnings
	bash scripts/lint-rust-imports.sh
	$(MAKE) --no-print-directory test

audit:
	cargo deny check
