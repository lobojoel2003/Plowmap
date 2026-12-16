# Plowmap developer commands. Run `make help`.

.PHONY: help check solver-check web-check web-integration android-check version demo up down

help: ## Show this help
	@grep -E '^[a-z-]+:.*## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*## "}; {printf "  %-16s %s\n", $$1, $$2}'

check: version solver-check web-check android-check ## Run every check CI runs (except integration)

version: ## Check that all version numbers match VERSION
	python3 scripts/version.py check

solver-check: ## Lint, type-check and test the solver
	cd solver && ruff check src tests && ruff format --check src tests && mypy && pytest -q

web-check: ## Lint, type-check, unit-test and build the web app
	cd web && npm run lint && npm run check && npm test && npm run build

web-integration: ## Integration tests (needs PostGIS and the solver on :8000)
	cd web && npm run test:integration

android-check: ## Android tests, lint and debug APK
	cd android && ./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

demo: ## Seed Maple Falls and simulate a storm on a running server (PLOWMAP_URL, ADMIN_PASSWORD)
	cd web && node scripts/demo.js all

up: ## Start Plowmap with docker compose
	docker compose up -d

down: ## Stop Plowmap
	docker compose down
