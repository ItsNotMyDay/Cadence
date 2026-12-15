# Cadence

Cadence is a self-hosted personal productivity assistant and task planner. It combines AI-assisted goal decomposition, capacity-aware daily planning and a native Android assistant connected to an LLM running on your own computer.

## Repository layout

- `backend/` — FastAPI, SQLite, authentication, planning API and LLM integration.
- `mobile/` — React Native + Expo client for Android and iOS.
- `cade/` — standalone native Android assistant built with Kotlin and Jetpack Compose.
- `cade-gateway/` — authenticated network bridge from Cade on the phone to the LLM service on the computer.
- `contracts/` — OpenAPI contracts and request/response examples.
- `docs/` — architecture, database, API and engineering decisions.
- `scripts/` — development and maintenance helpers for Windows and Linux.

## Local AI connection

The Android client connects to Cade Gateway on the computer. Gateway forwards requests to the OpenAI-compatible LLM API running locally on that same computer. By default, the upstream LLM endpoint is `http://127.0.0.1:8080/v1`.

Gateway listens on `0.0.0.0:8765`, meaning it accepts connections through all IPv4 network interfaces. **Do not enter `0.0.0.0` in the phone app.** In Cade, use the computer's actual reachable IP address on the network path shared with the phone. This can be:

- an address assigned by a VPN such as Tailscale, NetBird or another mesh VPN;
- the computer's LAN/Wi-Fi address;
- another routed IP address that the phone can reach.

The API URL has this form:

```text
http://<computer-ip>:8765/v1
```

The Gateway API requires its own Bearer token. Strata/the LLM service remains on the computer's loopback interface and is not exposed directly to the phone. Plain HTTP does not encrypt traffic; use a trusted network or VPN, restrict inbound firewall access to trusted client addresses, and do not expose the Gateway port to the public internet.

See [Cade Gateway setup](cade-gateway/README.md) for Windows setup, firewall and connection details.

## Backend quick start

See [backend/README.md](backend/README.md) for Windows setup, database migrations, first-user creation and local development commands.

## Mobile quick start

See [mobile/README.md](mobile/README.md) for Expo setup, Android Emulator and physical-phone connection instructions.

## Cade Android client

The native Cade client locks the interface to portrait orientation. Model requests continue in an Android foreground service after the user leaves the app; an ongoing notification shows that a response is being generated, and a completion notification appears when it finishes. Sensitive tool actions still require explicit confirmation through notification actions. Alarm and timer tools pass requests to the system Clock app with `EXTRA_SKIP_UI`, asking it to set them without opening an intermediate setup screen; support depends on the Clock app installed on the device.
