# DSH Desktop — Native Desktop GUI for DeepSeek Harness

A native Electron-based desktop wrapper for the DeepSeek Harness Web UI, providing a desktop-native experience with system tray integration, keyboard shortcuts, and window management.

## Features

- **Native Desktop Experience**: Runs in its own window with no browser chrome
- **System Tray**: Minimize to tray for background access
- **Keyboard Shortcuts**: Ctrl+R reload, Ctrl+Q quit, Ctrl+, settings
- **Auto-Connection**: Automatically connects to the configured DSH instance
- **Connection Error Handling**: Smart retry with status page
- **Window Persistence**: Remembers window size and position
- **Single Instance**: Prevents duplicate windows
- **Dark Mode**: Follows system preference

## Quick Start

```bash
# Install dependencies
cd apps/electron-dsh
npm install

# Start the app
npm start
```

## Building

```bash
# Build Windows installer
npm run build:win

# Build for current platform
npm run dist
```

## Usage

1. Start DeepSeek Harness: `dsh --profile web`
2. Launch DSH Desktop
3. The app will connect to `http://127.0.0.1:3080`
4. Use the system tray to minimize/show the window
5. Keyboard shortcuts:
   - `Ctrl+R` - Reload
   - `Ctrl+Shift+R` - Force reload
   - `Ctrl+Q` - Quit
   - `Ctrl+,` - Settings
   - `F11` - Toggle fullscreen

## Configuration

Configuration is stored in the app's user data directory:
- Windows: `%APPDATA%/DSH Desktop/`
- macOS: `~/Library/Application Support/DSH Desktop/`
- Linux: `~/.config/DSH Desktop/`

## Development

```bash
# Run with dev tools
npm start -- --dev

# Watch for changes
npm run dev
```

## Project Structure

```
apps/electron-dsh/
├── src/
│   ├── main.js          # Main process
│   ├── preload.js       # Preload script (context bridge)
│   └── error.html       # Connection error page
├── assets/              # App icons
├── package.json
└── README.md
```

## License

MIT