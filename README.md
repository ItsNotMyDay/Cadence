# Cadence

Cadence is a personal task planner designed to make large goals manageable through AI-assisted decomposition and calm, capacity-aware daily planning.

## Repository layout

- backend/ — FastAPI, SQLite, authentication, planning API and local LLM integration.
- mobile/ — React Native + Expo client for Android and iOS.
- contracts/ — OpenAPI contracts and request/response examples.
- docs/ — architecture, database, API and engineering decisions.
- scripts/ — development and maintenance helpers for Windows and Linux.

## Backend quick start

See backend/README.md for Windows setup, database migrations, first-user creation and local development commands.

## Mobile quick start

See [mobile/README.md](mobile/README.md) for Expo setup, Android Emulator and physical-phone connection instructions.

## Local AI runtime

The backend connects to Strata through its OpenAI-compatible API. By default it expects Strata on http://127.0.0.1:8080/v1. The mobile app must never connect to the LLM runtime directly.
