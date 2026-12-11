# Cadence Mobile

React Native client for Android and iOS, built with Expo SDK 58, React Native 0.88, TypeScript and Expo Router.

## Requirements

- Node.js 22.13 or newer (SDK 58 requirement).
- npm.
- Android Studio and an Android SDK for an Android emulator or native Android build.
- The Cadence backend running on the development PC.

## Install and start

From the repository root in PowerShell:

    cd mobile
    Copy-Item .env.example .env
    npm install
    npx expo install --check
    npx expo start

Open the project in a compatible Expo Go client, or start an Android emulator and press A in the Expo terminal. For a native Android development build, use:

    npx expo run:android

## Connecting to the backend

The app never connects to Strata. It communicates only with the Cadence API.

Default addresses:

- Android Emulator: http://10.0.2.2:8000/api/v1
- iOS Simulator: http://127.0.0.1:8000/api/v1

For a physical phone, the phone and development PC must be on the same local network. In the login screen, enter the PC's LAN IP, for example:

    http://192.168.1.25:8000/api/v1

Find the PC address with ipconfig. The API must listen on the network interface, not only localhost. Start it from the backend directory with:

    uv run uvicorn app.main:app --reload --host 0.0.0.0 --port 8000

Allow inbound TCP port 8000 through Windows Firewall for the private network profile. Keep the Strata server bound to localhost; the backend is the only service that needs to call it.

You can also set EXPO_PUBLIC_API_URL in mobile/.env to provide a default URL. The login screen allows you to override and save it on the device.

The current local-development app configuration permits cleartext HTTP for the LAN API. Before publishing a production build, use an HTTPS API endpoint and remove android.usesCleartextTraffic from app.json.

## First account

There is no public registration screen yet. Create the first account from the backend terminal:

    cd backend
    uv run python -m scripts.create_user

Then use that username and password on the mobile login screen.

## What is implemented

- Login, logout, session restoration and refresh-token rotation.
- Encrypted device storage for access and refresh tokens with Expo SecureStore.
- Editable API server address for emulator and physical-device development.
- Today screen with the generated daily plan and the ability to generate a week.
- Project list and project creation.
- Project detail with task creation and completion.
- AI decomposition job submission, progress polling, draft review, cancellation and user-confirmed apply.

## Development checks

    npm run typecheck
    npx expo export --platform android
