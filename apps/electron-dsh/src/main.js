const { app, BrowserWindow, Menu, Tray, dialog, shell, nativeImage } = require('electron')
const path = require('path')
const Store = require('electron-store')

const store = new Store({
  defaults: {
    host: '127.0.0.1',
    port: 3080,
    windowBounds: { width: 1200, height: 800 },
    autoConnect: true,
    darkMode: 'system', // 'system' | 'light' | 'dark'
  },
})

let mainWindow = null
let tray = null
let isQuitting = false

function createWindow() {
  const { width, height } = store.get('windowBounds')

  mainWindow = new BrowserWindow({
    width,
    height,
    minWidth: 480,
    minHeight: 320,
    title: 'DSH Desktop',
    icon: path.join(__dirname, '..', 'assets', 'icon.png'),
    webPreferences: {
      nodeIntegration: false,
      contextIsolation: true,
      webSecurity: false,
      allowRunningInsecureContent: true,
      preload: path.join(__dirname, 'preload.js'),
    },
    show: true,
  })

  // Load the DSH Web UI
  const host = store.get('host')
  const port = store.get('port')
  const url = `http://${host}:${port}`

  console.log(`DSH Desktop: Loading ${url}`)
  mainWindow.loadURL(url, { bypassCSP: true }).catch((err) => {
    console.error(`DSH Desktop: Failed to load ${url}:`, err.message)
    // Show connection error page if server is not available
    mainWindow.loadFile(path.join(__dirname, 'error.html'), {
      query: { host, port: String(port) },
    })
  })

  // Show window when ready
  mainWindow.once('ready-to-show', () => {
    mainWindow.show()
  })

  // Save window bounds
  mainWindow.on('resize', () => {
    const { width, height } = mainWindow.getBounds()
    store.set('windowBounds', { width, height })
  })

  // Handle external links
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    shell.openExternal(url)
    return { action: 'deny' }
  })

  // Build application menu
  const menuTemplate = [
    {
      label: 'DSH Desktop',
      submenu: [
        {
          label: 'Settings',
          accelerator: 'CmdOrCtrl+,',
          click: () => showSettings(),
        },
        { type: 'separator' },
        {
          label: 'Reload',
          accelerator: 'CmdOrCtrl+R',
          click: () => mainWindow.reload(),
        },
        {
          label: 'Force Reload',
          accelerator: 'CmdOrCtrl+Shift+R',
          click: () => mainWindow.webContents.reloadIgnoringCache(),
        },
        { type: 'separator' },
        { label: 'Quit', accelerator: 'CmdOrCtrl+Q', click: () => app.quit() },
      ],
    },
    {
      label: 'Edit',
      submenu: [
        { role: 'undo' },
        { role: 'redo' },
        { type: 'separator' },
        { role: 'cut' },
        { role: 'copy' },
        { role: 'paste' },
        { role: 'selectAll' },
      ],
    },
    {
      label: 'View',
      submenu: [
        { role: 'toggleDevTools' },
        { type: 'separator' },
        { role: 'zoomIn' },
        { role: 'zoomOut' },
        { role: 'resetZoom' },
        { type: 'separator' },
        { role: 'togglefullscreen' },
      ],
    },
    {
      label: 'Help',
      submenu: [
        {
          label: 'About DSH Desktop',
          click: () => {
            dialog.showMessageBox(mainWindow, {
              type: 'info',
              title: 'About DSH Desktop',
              message: 'DSH Desktop v1.0.0',
              detail: 'DeepSeek Harness Desktop GUI\n\nA native Electron wrapper for the DSH Web UI.\n\nConnect to any running DSH instance for a desktop-native agent experience.',
            })
          },
        },
      ],
    },
  ]

  const menu = Menu.buildFromTemplate(menuTemplate)
  Menu.setApplicationMenu(menu)

  // Handle navigation
  mainWindow.webContents.on('will-navigate', (event, url) => {
    // Allow navigation within the DSH server
    const currentUrl = `http://${host}:${port}`
    if (!url.startsWith(currentUrl)) {
      event.preventDefault()
      shell.openExternal(url)
    }
  })

  mainWindow.on('closed', () => {
    mainWindow = null
  })

  // Create tray icon
  createTray()
}

function createTray() {
  // Create a simple tray icon using nativeImage
  const icon = nativeImage.createEmpty()
  tray = new Tray(icon)
  tray.setToolTip('DSH Desktop')

  const contextMenu = Menu.buildFromTemplate([
    {
      label: 'Show Window',
      click: () => {
        if (mainWindow) {
          mainWindow.show()
          mainWindow.focus()
        }
      },
    },
    { type: 'separator' },
    {
      label: 'Quit',
      click: () => {
        isQuitting = true
        app.quit()
      },
    },
  ])

  tray.setContextMenu(contextMenu)
  tray.on('double-click', () => {
    if (mainWindow) {
      mainWindow.show()
      mainWindow.focus()
    }
  })
}

function showSettings() {
  // Simple settings dialog
  const host = store.get('host')
  const port = store.get('port')

  dialog.showMessageBox(mainWindow, {
    type: 'question',
    title: 'Connection Settings',
    message: 'Current connection:',
    detail: `Host: ${host}\nPort: ${port}\n\nTo change settings, edit the config file or restart with environment variables:\nDSH_HOST=host DSH_PORT=port dsh-desktop`,
    buttons: ['OK', 'Open Config'],
  }).then(({ response }) => {
    if (response === 1) {
      // Open config file location
      const configPath = app.getPath('userData')
      shell.openPath(configPath)
    }
  })
}

// App lifecycle
app.whenReady().then(createWindow)

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') {
    app.quit()
  }
})

app.on('activate', () => {
  if (mainWindow === null) {
    createWindow()
  }
})

app.on('before-quit', () => {
  isQuitting = true
})

// Prevent multiple instances
const gotLock = app.requestSingleInstanceLock()
if (!gotLock) {
  app.quit()
} else {
  app.on('second-instance', () => {
    if (mainWindow) {
      if (mainWindow.isMinimized()) mainWindow.restore()
      mainWindow.show()
      mainWindow.focus()
    }
  })
}