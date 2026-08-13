# DSH Applications

This directory contains the DeepSeek Harness application frontends.

## Current Applications

### `web/` — Web UI (Vite + React SPA)
The primary browser-based GUI. Built with Vite and React 18. Served by `dsh --profile web`.

### `cli/` — CLI/TUI (Terminal UI)
The command-line interface. Profiles, plugin management, and the `dsh` binary.

### `android/` — DSH Mobile (Android Native)
A native Android WebView wrapper for the DSH Web UI. Provides a mobile-optimized experience with:
- Full DSH Web UI inside a native Android app
- Connection management (host/port configuration)
- Navigation drawer for quick actions
- Dark mode support
- JavaScript bridge for native features

**Build:**
```bash
cd apps/android
./gradlew assembleDebug
```

### `electron-dsh/` — DSH Desktop (Electron)
A native Electron desktop wrapper for the DSH Web UI. Provides a desktop-native experience with:
- System tray integration
- Keyboard shortcuts
- Window persistence
- Connection error handling with retry
- Single instance lock

**Quick Start:**
```bash
cd apps/electron-dsh
npm install
npm start
```

## Quick Launch

### Desktop GUI (Browser App Mode)
```bash
apps\launch-desktop-gui.bat
```

This launches the DSH Web UI in a Chrome app-mode window, providing a desktop-native feel without requiring Electron.

### Desktop GUI (via Cordis Plugin)
When running `dsh --profile web`, use the `desktop_gui` tool (action: "open") to launch the desktop window directly from the agent.

### Mobile App
Build and install the Android APK on your device:
```bash
cd apps/android
./gradlew installDebug
```

## Architecture

- **Plugin-based**: The Cordis desktop GUI plugin (`desktop_gui` tool) is a dynamic plugin that can be loaded at runtime.
- **Standalone apps**: The Electron and Android apps are standalone wrappers that connect to any running DSH instance.
- **PWA support**: The existing web UI is already a PWA and can be installed on mobile devices directly from the browser.