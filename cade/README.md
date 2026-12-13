# Cade — Android AI Assistant

Standalone Android client for Cade Gateway, which securely proxies requests to Strata running on the PC.

## Current features
- Native Compose chat, model discovery and streaming chat completions.
- Russian speech-to-text input inside the app using Android's speech recognition provider.
- Text-to-speech playback for assistant responses.
- Optional foreground wake phrase listener for «Привет, Кэйд» while the app is minimized or the screen is locked.
- Wake phrase detection opens a notification; any words spoken after the wake phrase are passed into the chat input when Android opens the app.

## Voice mode notes
Enable one or both wake modes in Settings. Android asks for microphone and notification permissions. Start the listener while Cade is visible; Android restricts starting microphone foreground services from the background. The service displays an ongoing notification while listening.

The wake listener uses the device's configured Android speech recognition provider, not a dedicated low-power on-device hotword engine. Availability, offline recognition, battery use, and lock-screen reliability depend on the device and provider. Some manufacturers may stop background services unless battery optimization is disabled for Cade. A notification tap is required to bring the app to the foreground; Android may prevent apps from opening activities directly from the background.

## Run
Open this `cade/` directory in Android Studio (JDK 17, Android SDK 36). Configure the API base URL as `https://<pc>.<tailnet>.ts.net/v1` when using Tailscale Serve. The endpoint must expose `GET /models` and `POST /chat/completions`.

Do not expose an unauthenticated Strata endpoint to the public internet. Use a private VPN and HTTPS.
