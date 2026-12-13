# Cade — Android AI Assistant

Standalone Android client for a self-hosted OpenAI-compatible LLM endpoint (initially Strata).

Stage 1 includes a native Compose chat, model discovery, endpoint settings and streaming chat completions. Voice, Room memory, tool execution and the PC Gateway are planned next.

## Run
Open this `cade/` directory in Android Studio (JDK 17, Android SDK 36). Configure the API base URL as `https://<pc>.<tailnet>.ts.net/v1` when using Tailscale Serve. The endpoint must expose `GET /models` and `POST /chat/completions`.

Do not expose an unauthenticated Strata endpoint to the public internet. Use a private VPN and HTTPS.
