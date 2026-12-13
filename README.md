# Cadence

Cadence is a personal task planner designed to make large goals manageable through AI-assisted decomposition and calm, capacity-aware daily planning.

## Repository layout

- backend/ — FastAPI, SQLite, authentication, planning API and local LLM integration.
- mobile/ — React Native + Expo client for Android and iOS.
- cade/ — standalone native Android assistant built with Kotlin and Jetpack Compose.
- cade-gateway/ — local Gateway service between Cade and Strata.
- contracts/ — OpenAPI contracts and request/response examples.
- docs/ — architecture, database, API and engineering decisions.
- scripts/ — development and maintenance helpers for Windows and Linux.

## Backend quick start

See backend/README.md for Windows setup, database migrations, first-user creation and local development commands.

## Mobile quick start

See [mobile/README.md](mobile/README.md) for Expo setup, Android Emulator and physical-phone connection instructions.

## Local AI runtime

The backend connects to Strata through its OpenAI-compatible API. By default it expects Strata on http://127.0.0.1:8080/v1. The mobile app must never connect to the LLM runtime directly.

## Cade Android client

The native Cade client locks the interface to portrait orientation. Model requests continue in an Android foreground service after the user leaves the app; an ongoing notification shows that a response is being generated, and a completion notification appears when it finishes. Sensitive tool actions still require explicit confirmation through notification actions. Alarm and timer tools pass requests to the system Clock app with `EXTRA_SKIP_UI`, asking it to set them without opening an intermediate setup screen; support depends on the Clock app installed on the device.
