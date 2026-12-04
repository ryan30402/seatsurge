# Shortcuts for the commands you run every day. `make help` lists them.

.DEFAULT_GOAL := help
.PHONY: help up down infra backend frontend test test-backend test-frontend loadtest verify logs

help: ## Show this list
	@grep -E '^[a-z-]+:.*## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*## "}; {printf "  %-15s %s\n", $$1, $$2}'

up: ## Build and start everything (app on http://localhost:3000)
	docker compose up --build

down: ## Stop everything and delete the database volume
	docker compose down --volumes

infra: ## Start only PostgreSQL, Redis and Kafka (run the apps yourself)
	docker compose up postgres redis kafka

backend: ## Run the backend from source against `make infra`
	cd backend && mvn spring-boot:run

frontend: ## Run the frontend dev server (http://localhost:5173)
	cd frontend && npm install && npm run dev

test: test-backend test-frontend ## Run every test suite

test-backend: ## Backend unit + integration tests (needs Docker for Testcontainers)
	cd backend && mvn -B verify

test-frontend: ## Frontend lint, type check, unit tests
	cd frontend && npm run lint && npm run typecheck && npm test

loadtest: ## Simulate an on-sale rush with k6 (start the stack with RATE_LIMIT_ENABLED=false first)
	k6 run loadtest/on-sale-rush.js

verify: ## Check the database for oversold seats and other broken invariants
	docker compose exec -T postgres psql -U seatsurge -d seatsurge < loadtest/verify-invariants.sql

logs: ## Follow backend logs
	docker compose logs -f backend
