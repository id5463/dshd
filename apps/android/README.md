# DSH Mobile — Android Client for DeepSeek Harness

A native Android WebView wrapper for the DeepSeek Harness Web UI, providing a mobile-optimized experience.

## Features

- **WebView-based UI**: Full DeepSeek Harness Web UI inside a native Android app
- **Connection Management**: Connect to any DSH instance by host/port
- **Offline Detection**: Automatic connection status feedback
- **Navigation Drawer**: Quick access to connect, disconnect, refresh, and settings
- **Settings Persistence**: Save connection details for quick reconnection
- **Dark Mode Support**: Follows system dark mode settings
- **JavaScript Bridge**: Native APIs available from the web UI

## Building

### Prerequisites

- Android SDK (API 33 recommended)
- JDK 17
- Gradle 8.12 (bundled wrapper)

### Build Commands

```bash
# Debug build
cd apps/android
./gradlew assembleDebug

# Release build
./gradlew assembleRelease

# Install on connected device
./gradlew installDebug
```

### APK Location

- Debug: `app/build/outputs/apk/debug/app-debug.apk`
- Release: `app/build/outputs/apk/release/app-release-unsigned.apk`

## Usage

1. Start DeepSeek Harness: `dsh --profile web`
2. Open DSH Mobile on your Android device
3. The app will auto-connect to `127.0.0.1:3080`
4. For remote connections, go to Settings and enter the server's host/port
5. Use the navigation drawer for quick actions

## Connection

The app connects to the DSH Web UI through HTTP. For local development:
- Emulator: Use `10.0.2.2:3080` (maps to host machine's localhost)
- Physical device: Use the computer's LAN IP address shown when starting DSH

## Architecture

```
app/src/main/java/com/dsh/mobile/
├── MainActivity.java      # Main WebView activity
├── SettingsActivity.java   # Connection settings
├── ConnectionManager.java  # Connection state management
└── WebAppInterface.java    # JavaScript bridge for native features
```

## License

MIT