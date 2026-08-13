const { app, BrowserWindow, Menu, Tray, dialog, shell, nativeImage } = require('electron')
const path = require('path')
const { spawn } = require('child_process')
const http = require('http')
const Store = require('electron-store')

const store = new Store({
  defaults: {
    host: '127.0.0.1',
    port: 3080,
    windowBounds: { width: 1200, height: 800 },
    autoStartDsh: true,
  },
})

let mainWindow = null
let tray = null
let dshProcess = null
let isQuitting = false

// 查找 dsh 命令
function findDshCommand() {
  // 开发环境：从 monorepo 源码启动
  const devPaths = [
    path.join(__dirname, '..', '..', '..', 'node_modules', '.bin', 'dsh'),
    path.join(__dirname, '..', '..', '..', 'node_modules', '.bin', 'dsh.cmd'),
    path.join(__dirname, '..', '..', 'cli', 'lib', 'bin.js'),
  ]
  for (const p of devPaths) {
    try { require.resolve(p); return p } catch {}
  }
  return 'dsh' // 兜底：走 PATH
}

function isDshRunning(host, port) {
  return new Promise((resolve) => {
    const req = http.get(`http://${host}:${port}`, (res) => {
      resolve(res.statusCode === 200)
    })
    req.on('error', () => resolve(false))
    req.setTimeout(2000, () => { req.destroy(); resolve(false) })
  })
}

function waitForDsh(host, port, timeoutMs = 30000) {
  const start = Date.now()
  return new Promise((resolve, reject) => {
    const check = async () => {
      const running = await isDshRunning(host, port)
      if (running) { resolve(true); return }
      if (Date.now() - start > timeoutMs) {
        reject(new Error('DSH did not start within timeout'))
        return
      }
      setTimeout(check, 500)
    }
    check()
  })
}

function startDshInBackground(host, port) {
  return new Promise((resolve, reject) => {
    const dshCmd = findDshCommand()
    const args = ['--profile', 'web']
    if (host !== '127.0.0.1') args.push('--host', host)
    if (port !== 3080) args.push('--port', String(port))

    console.log(`DSH Desktop: Starting "${dshCmd} ${args.join(' ')}"`)

    const isDev = dshCmd.endsWith('.js')
    dshProcess = spawn(isDev ? process.execPath : dshCmd, isDev ? [dshCmd, ...args] : args, {
      cwd: path.join(__dirname, '..', '..', '..'),
      detached: false,
      stdio: ['ignore', 'pipe', 'pipe'],
    })

    dshProcess.stdout.on('data', (data) => {
      const text = data.toString()
      console.log(`[dsh] ${text.trim()}`)
      // 当 dsh 打印 URL 时，说明服务器已就绪
      if (text.includes('dsh web: http://')) {
        resolve()
      }
    })

    dshProcess.stderr.on('data', (data) => {
      console.error(`[dsh] ${data.toString().trim()}`)
    })

    dshProcess.on('error', (err) => {
      console.error(`DSH Desktop: Failed to start dsh:`, err.message)
      reject(err)
    })

    dshProcess.on('exit', (code) => {
      console.log(`DSH Desktop: dsh exited with code ${code}`)
      dshProcess = null
    })

    // 兜底：如果 stdout 没抓到 URL，用超时轮询
    waitForDsh(host, port, 60000).then(resolve).catch(reject)
  })
}

function createLoadingWindow() {
  const loading = new BrowserWindow({
    width: 600,
    height: 400,
    frame: false,
    center: true,
    resizable: false,
    show: true,
    backgroundColor: '#1a1a2e',
    webPreferences: { nodeIntegration: false, contextIsolation: true },
  })
  loading.loadFile(path.join(__dirname, 'loading.html'))
  return loading
}

function createWindow() {
  const { width, height } = store.get('windowBounds')

  mainWindow = new BrowserWindow({
    width,
    height,
    minWidth: 480,
    minHeight: 320,
    title: 'DSH Desktop',
    webPreferences: {
      nodeIntegration: false,
      contextIsolation: true,
      webSecurity: false,
      allowRunningInsecureContent: true,
      preload: path.join(__dirname, 'preload.js'),
    },
    show: true,
  })

  const host = store.get('host')
  const port = store.get('port')
  const url = `http://${host}:${port}`

  console.log(`DSH Desktop: Loading ${url}`)
  mainWindow.loadURL(url, { bypassCSP: true }).catch((err) => {
    console.error(`DSH Desktop: Failed to load ${url}:`, err.message)
    mainWindow.loadFile(path.join(__dirname, 'error.html'), {
      query: { host, port: String(port) },
    })
  })

  // 窗口事件
  mainWindow.on('closed', () => { mainWindow = null })

  // 菜单
  const menuTemplate = [
    {
      label: 'DSH Desktop',
      submenu: [
        {
          label: 'Restart DSH Server',
          accelerator: 'CmdOrCtrl+Shift+R',
          click: () => restartDsh(),
        },
        { type: 'separator' },
        { label: 'Quit', accelerator: 'CmdOrCtrl+Q', click: () => app.quit() },
      ],
    },
    {
      label: 'Edit',
      submenu: [
        { role: 'undo' }, { role: 'redo' },
        { type: 'separator' },
        { role: 'cut' }, { role: 'copy' }, { role: 'paste' }, { role: 'selectAll' },
      ],
    },
    {
      label: 'View',
      submenu: [
        { role: 'toggleDevTools' },
        { type: 'separator' },
        { role: 'zoomIn' }, { role: 'zoomOut' }, { role: 'resetZoom' },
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
              detail: 'DeepSeek Harness Desktop GUI\n\nA native Electron wrapper for DSH.\nAutomatically starts DSH server on launch.',
            })
          },
        },
      ],
    },
  ]
  Menu.setApplicationMenu(Menu.buildFromTemplate(menuTemplate))

  // 外部链接处理
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    shell.openExternal(url)
    return { action: 'deny' }
  })

  // 系统托盘
  createTray()
}

function createTray() {
  tray = new Tray(nativeImage.createEmpty())
  tray.setToolTip('DSH Desktop')
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Show Window', click: () => { if (mainWindow) { mainWindow.show(); mainWindow.focus() } } },
    { type: 'separator' },
    { label: 'Quit', click: () => { isQuitting = true; app.quit() } },
  ]))
  tray.on('double-click', () => { if (mainWindow) { mainWindow.show(); mainWindow.focus() } })
}

function restartDsh() {
  if (dshProcess) {
    dshProcess.kill()
    dshProcess = null
  }
  if (mainWindow) {
    mainWindow.loadFile(path.join(__dirname, 'loading.html'))
  }
  startDshInBackground(store.get('host'), store.get('port'))
    .then(() => {
      const url = `http://${store.get('host')}:${store.get('port')}`
      if (mainWindow) mainWindow.loadURL(url, { bypassCSP: true })
    })
    .catch((err) => {
      if (mainWindow) {
        mainWindow.loadFile(path.join(__dirname, 'error.html'), {
          query: { host: store.get('host'), port: String(store.get('port')) },
        })
      }
    })
}

// ===== 启动流程 =====

app.whenReady().then(async () => {
  const host = store.get('host')
  const port = store.get('port')

  // 检查 DSH 是否已在运行
  const alreadyRunning = await isDshRunning(host, port)

  if (alreadyRunning) {
    console.log('DSH Desktop: DSH already running, connecting...')
    createWindow()
  } else if (store.get('autoStartDsh')) {
    // 自动启动 DSH
    console.log('DSH Desktop: Starting DSH server...')
    const loading = createLoadingWindow()

    try {
      await startDshInBackground(host, port)
      console.log('DSH Desktop: DSH started, opening window...')
      loading.close()
      createWindow()
    } catch (err) {
      console.error('DSH Desktop: Failed to start DSH:', err.message)
      loading.close()
      createWindow() // 会显示错误页
    }
  } else {
    createWindow() // 直接显示错误页
  }
})

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit()
})

app.on('before-quit', () => {
  isQuitting = true
  if (dshProcess) {
    console.log('DSH Desktop: Stopping dsh server...')
    dshProcess.kill()
    dshProcess = null
  }
})

// 单实例锁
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