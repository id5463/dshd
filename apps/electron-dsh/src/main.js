const { app, BrowserWindow, Menu, Tray, dialog, shell, nativeImage, ipcMain } = require('electron')
const path = require('path')
const { spawn } = require('child_process')
const http = require('http')
const Store = require('electron-store')
const QRCode = require('qrcode')

const store = new Store({
  defaults: {
    host: '127.0.0.1',
    port: 3080,
    windowBounds: { width: 1200, height: 800 },
    autoStartDsh: true,
    peerId: 'dsh-' + Math.random().toString(36).substring(2, 6).toUpperCase(),
  },
})

let mainWindow = null
let p2pBridge = null
let tray = null
let dshProcess = null
let isQuitting = false
let p2pReady = false
let connectedPhones = {}

// ====== P2P 桥接 ======

function createP2PBridge() {
  const peerId = store.get('peerId')
  p2pBridge = new BrowserWindow({
    width: 1, height: 1,
    show: false,
    webPreferences: {
      nodeIntegration: true,
      contextIsolation: false,
    },
  })
  p2pBridge.loadFile(path.join(__dirname, 'p2p-bridge.html'), { query: { peerId } })
  p2pBridge.on('closed', () => { p2pBridge = null })
}

// IPC: P2P 就绪
ipcMain.on('p2p-ready', (event, id) => {
  p2pReady = true
  store.set('peerId', id)
  console.log(`DSH Desktop: P2P ready! Peer ID: ${id}`)
  // 更新连接信息窗口
  if (mainWindow) mainWindow.webContents.send('p2p-status', { peerId: id, connected: Object.keys(connectedPhones) })
})

// IPC: 新连接
ipcMain.on('p2p-connection', (event, { connId, type }) => {
  connectedPhones[connId] = { type, connectedAt: new Date() }
  console.log(`DSH Desktop: Phone connected: ${connId}`)
  if (mainWindow) mainWindow.webContents.send('p2p-status', { peerId: store.get('peerId'), connected: Object.keys(connectedPhones) })
})

// IPC: 断开
ipcMain.on('p2p-disconnected', (event, connId) => {
  delete connectedPhones[connId]
  console.log(`DSH Desktop: Phone disconnected: ${connId}`)
  if (mainWindow) mainWindow.webContents.send('p2p-status', { peerId: store.get('peerId'), connected: Object.keys(connectedPhones) })
})

// IPC: HTTP 请求代理
ipcMain.on('p2p-http-request', (event, { connId, requestId, method, path: reqPath, headers, body }) => {
  const host = store.get('host')
  const port = store.get('port')
  const options = {
    hostname: host,
    port,
    path: reqPath,
    method: method || 'GET',
    headers: headers || {},
  }

  const proxyReq = http.request(options, (proxyRes) => {
    let data = ''
    proxyRes.on('data', (chunk) => { data += chunk })
    proxyRes.on('end', () => {
      // 发送响应回 P2P 桥接
      if (p2pBridge) {
        p2pBridge.webContents.send('p2p-http-response', {
          connId,
          requestId,
          status: proxyRes.statusCode,
          headers: proxyRes.headers,
          body: data,
        })
      }
    })
  })

  proxyReq.on('error', (err) => {
    console.error('DSH Desktop: Proxy error:', err.message)
    if (p2pBridge) {
      p2pBridge.webContents.send('p2p-http-response', {
        connId, requestId,
        status: 502,
        headers: {},
        body: JSON.stringify({ error: err.message }),
      })
    }
  })

  if (body) proxyReq.write(body)
  proxyReq.end()
})

// IPC: 获取连接列表
ipcMain.on('p2p-connections-list', (event, conns) => {
  // 更新 connectedPhones
})

// 生成二维码数据 URL
async function generateQRDataURL(text) {
  try {
    return await QRCode.toDataURL(text, { width: 300, margin: 2, color: { dark: '#1a73e8', light: '#ffffff' } })
  } catch {
    return null
  }
}

// ====== DSH 服务器管理 ======

function findDshCommand() {
  const devPaths = [
    path.join(__dirname, '..', '..', '..', 'node_modules', '.bin', 'dsh'),
    path.join(__dirname, '..', '..', '..', 'node_modules', '.bin', 'dsh.cmd'),
    path.join(__dirname, '..', '..', 'cli', 'lib', 'bin.js'),
  ]
  for (const p of devPaths) {
    try { require.resolve(p); return p } catch {}
  }
  return 'dsh'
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
      if (text.includes('dsh web: http://')) resolve()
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

    waitForDsh(host, port, 60000).then(resolve).catch(reject)
  })
}

// ====== 窗口管理 ======

function createConnectionWindow() {
  const peerId = store.get('peerId')
  const host = store.get('host')
  const port = store.get('port')
  const localUrl = `http://${host}:${port}`

  const connWin = new BrowserWindow({
    width: 480,
    height: 620,
    resizable: false,
    title: 'DSH Desktop - Remote Connection',
    webPreferences: { nodeIntegration: false, contextIsolation: true },
    parent: mainWindow,
  })

  // 生成二维码
  generateQRDataURL(JSON.stringify({ peerId, url: localUrl })).then((qrDataUrl) => {
    connWin.loadURL(`data:text/html;charset=utf-8,${encodeURIComponent(`
<!DOCTYPE html>
<html>
<head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  * { margin: 0; padding: 0; box-sizing: border-box; }
  body { font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
         background: #1a1a2e; color: #e0e0e0; display: flex; justify-content: center; padding: 24px; }
  .card { background: #16213e; border-radius: 12px; padding: 32px; max-width: 420px; width: 100%; text-align: center; }
  h1 { font-size: 20px; margin-bottom: 8px; color: #fff; }
  .subtitle { font-size: 13px; color: #a0a0b0; margin-bottom: 24px; }
  .code-box { background: #0f3460; border-radius: 8px; padding: 16px; margin-bottom: 20px; }
  .code { font-size: 32px; font-weight: 700; letter-spacing: 4px; color: #1a73e8; font-family: monospace; }
  .hint { font-size: 11px; color: #666; margin-top: 8px; }
  .qr { margin: 16px auto; width: 200px; height: 200px; background: #fff; border-radius: 8px; padding: 8px; display: flex; align-items: center; justify-content: center; }
  .qr img { width: 100%; height: 100%; }
  .lan-info { background: #1a1a2e; border-radius: 6px; padding: 12px; margin-top: 16px; font-size: 12px; }
  .lan-info dt { color: #1a73e8; font-weight: 600; margin-top: 8px; }
  .lan-info dt:first-child { margin-top: 0; }
  .lan-info dd { color: #a0a0b0; margin-left: 0; margin-top: 2px; word-break: break-all; }
  .status { margin-top: 16px; padding: 8px; border-radius: 6px; font-size: 13px; }
  .status.online { background: #1b5e20; color: #81c784; }
  .status.offline { background: #b71c1c; color: #ef9a9a; }
</style></head>
<body>
  <div class="card">
    <h1>手机远程连接</h1>
    <p class="subtitle">在 DSH Mobile App 中输入连接码，或扫描二维码</p>

    <div class="code-box">
      <div class="code" id="peerCode">${peerId}</div>
      <div class="hint">在手机上输入此连接码</div>
    </div>

    <div class="qr">
      <img src="${qrDataUrl || ''}" alt="QR Code">
    </div>
    <div class="hint">或用手机扫描二维码</div>

    <div class="lan-info">
      <dt>📡 局域网连接</dt>
      <dd>${localUrl}</dd>
      <dt>🔗 P2P 连接码</dt>
      <dd><b>${peerId}</b></dd>
      <dt>📱 已连接设备</dt>
      <dd id="phoneCount">0 台</dd>
    </div>

    <div class="status offline" id="statusBar">
      ⚪ 等待手机连接…
    </div>
  </div>
  <script>
    const { ipcRenderer } = require('electron')
    ipcRenderer.on('p2p-status', (event, { peerId, connected }) => {
      document.getElementById('peerCode').textContent = peerId
      document.getElementById('phoneCount').textContent = connected.length + ' 台'
      const bar = document.getElementById('statusBar')
      if (connected.length > 0) {
        bar.className = 'status online'
        bar.innerHTML = '🟢 已连接 ' + connected.length + ' 台设备: ' + connected.join(', ')
      } else {
        bar.className = 'status offline'
        bar.innerHTML = '⚪ 等待手机连接…'
      }
    })
  </script>
</body>
</html>`)})
  })
}

function createLoadingWindow() {
  const loading = new BrowserWindow({
    width: 600, height: 400,
    frame: false, center: true, resizable: false,
    backgroundColor: '#1a1a2e',
    webPreferences: { nodeIntegration: false, contextIsolation: true },
  })
  loading.loadFile(path.join(__dirname, 'loading.html'))
  return loading
}

function createWindow() {
  const { width, height } = store.get('windowBounds')
  const host = store.get('host')
  const port = store.get('port')
  const url = `http://${host}:${port}`

  mainWindow = new BrowserWindow({
    width, height, minWidth: 480, minHeight: 320,
    title: 'DSH Desktop',
    webPreferences: {
      nodeIntegration: false, contextIsolation: true,
      webSecurity: false, allowRunningInsecureContent: true,
      preload: path.join(__dirname, 'preload.js'),
    },
    show: true,
  })

  mainWindow.loadURL(url, { bypassCSP: true }).catch(() => {
    mainWindow.loadFile(path.join(__dirname, 'error.html'), {
      query: { host, port: String(port) },
    })
  })

  mainWindow.on('closed', () => { mainWindow = null })

  const menuTemplate = [
    {
      label: 'DSH Desktop',
      submenu: [
        {
          label: 'Remote Connection...',
          accelerator: 'CmdOrCtrl+R',
          click: () => createConnectionWindow(),
        },
        { type: 'separator' },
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
              detail: 'DeepSeek Harness Desktop GUI\n\nPeerJS-based remote connection supported.\nConnect via DSH Mobile app using the connection code.',
            })
          },
        },
      ],
    },
  ]
  Menu.setApplicationMenu(Menu.buildFromTemplate(menuTemplate))

  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    shell.openExternal(url)
    return { action: 'deny' }
  })

  createTray()
}

function createTray() {
  tray = new Tray(nativeImage.createEmpty())
  tray.setToolTip('DSH Desktop')
  tray.setContextMenu(Menu.buildFromTemplate([
    { label: 'Show Window', click: () => { if (mainWindow) { mainWindow.show(); mainWindow.focus() } } },
    { label: 'Remote Connection...', click: () => createConnectionWindow() },
    { type: 'separator' },
    { label: 'Quit', click: () => { isQuitting = true; app.quit() } },
  ]))
  tray.on('double-click', () => { if (mainWindow) { mainWindow.show(); mainWindow.focus() } })
}

function restartDsh() {
  if (dshProcess) { dshProcess.kill(); dshProcess = null }
  if (mainWindow) mainWindow.loadFile(path.join(__dirname, 'loading.html'))
  startDshInBackground(store.get('host'), store.get('port'))
    .then(() => {
      const url = `http://${store.get('host')}:${store.get('port')}`
      if (mainWindow) mainWindow.loadURL(url, { bypassCSP: true })
    })
    .catch(() => {
      if (mainWindow) mainWindow.loadFile(path.join(__dirname, 'error.html'), {
        query: { host: store.get('host'), port: String(store.get('port')) },
      })
    })
}

// ====== 启动 ======

app.whenReady().then(async () => {
  const host = store.get('host')
  const port = store.get('port')

  // 启动 PeerJS 桥接（无论如何都启动，用于远程连接）
  createP2PBridge()

  const alreadyRunning = await isDshRunning(host, port)
  if (alreadyRunning) {
    console.log('DSH Desktop: DSH already running, connecting...')
    createWindow()
  } else if (store.get('autoStartDsh')) {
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
      createWindow()
    }
  } else {
    createWindow()
  }
})

app.on('window-all-closed', () => {
  if (process.platform !== 'darwin') app.quit()
})

app.on('before-quit', () => {
  isQuitting = true
  if (dshProcess) { dshProcess.kill(); dshProcess = null }
})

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