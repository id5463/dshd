const { app, BrowserWindow, Menu, Tray, dialog, shell, nativeImage, ipcMain } = require('electron')
const path = require('path')
const { spawn } = require('child_process')
const http = require('http')
const Store = require('electron-store')
const QRCode = require('qrcode')
const { locales, defaultLocale } = require('./locale.js')

const store = new Store({
  defaults: {
    host: '127.0.0.1',
    port: 3080,
    windowBounds: { width: 1200, height: 800 },
    autoStartDsh: true,
    peerId: 'dsh-' + Math.random().toString(36).substring(2, 6).toUpperCase(),
    lang: defaultLocale,
  },
})

let lang = store.get('lang')
function t(key) { return (locales[lang] || locales.zh)[key] || key }
function setLang(l) { lang = l; store.set('lang', l) }

let mainWindow = null
let p2pBridge = null
let tray = null
let dshProcess = null
let peerServerPort = 9000
let isQuitting = false
let p2pReady = false
let connectedPhones = {}

// ====== P2P 桥接 (simple-peer + HTTP 信令) ======

let signalOffer = null // 存储 SDP offer，供手机获取

function createP2PBridge() {
  p2pBridge = new BrowserWindow({
    width: 1, height: 1,
    show: false,
    webPreferences: {
      nodeIntegration: true,
      contextIsolation: false,
    },
  })
  p2pBridge.loadFile(path.join(__dirname, 'p2p-bridge.html'))
  p2pBridge.on('closed', () => { p2pBridge = null })
}

// 启动 HTTP 信令端点（在 DSH 端口上）
function startSignalEndpoint() {
  try {
    // 注册一个简单的 HTTP 处理，通过 webServer 的 tapIndex 或直接监听
    // 由于 webServer 是第三方服务，我们直接在 DSH 端口上加一个简单的路由
    // 但实际上最简单的办法是用 Node.js 的 http 模块创建一个独立服务器
    const signalServer = require('http').createServer((req, res) => {
      // CORS
      res.setHeader('Access-Control-Allow-Origin', '*')
      res.setHeader('Access-Control-Allow-Methods', 'GET, POST, OPTIONS')
      res.setHeader('Access-Control-Allow-Headers', 'Content-Type')

      if (req.method === 'OPTIONS') { res.end(); return }

      if (req.method === 'GET' && req.url === '/signal') {
        // 手机获取 SDP offer
        if (signalOffer) {
          res.writeHead(200, { 'Content-Type': 'application/json' })
          res.end(JSON.stringify({ type: 'offer', data: signalOffer }))
        } else {
          res.writeHead(503, { 'Content-Type': 'application/json' })
          res.end(JSON.stringify({ error: 'No offer available yet' }))
        }
        return
      }

      if (req.method === 'POST' && req.url === '/signal') {
        // 手机发送 SDP answer
        let body = ''
        req.on('data', (chunk) => { body += chunk })
        req.on('end', () => {
          try {
            const answer = JSON.parse(body)
            if (answer.type === 'answer' && p2pBridge) {
              p2pBridge.webContents.send('p2p-signal-remote', answer.data)
              res.writeHead(200, { 'Content-Type': 'application/json' })
              res.end(JSON.stringify({ status: 'ok' }))
            } else {
              res.writeHead(400, { 'Content-Type': 'application/json' })
              res.end(JSON.stringify({ error: 'Invalid answer' }))
            }
          } catch (e) {
            res.writeHead(400, { 'Content-Type': 'application/json' })
            res.end(JSON.stringify({ error: e.message }))
          }
        })
        return
      }

      res.writeHead(404).end()
    })

    signalServer.listen(0, '127.0.0.1', () => {
      const signalPort = signalServer.address().port
      store.set('signalPort', signalPort)
      console.log(`DSH Desktop: Signal endpoint on port ${signalPort}`)
    })

    app.on('before-quit', () => { try { signalServer.close() } catch(e) {} })
  } catch (err) {
    console.log('DSH Desktop: Signal endpoint failed:', err.message)
  }
}

// IPC: SDP 信号数据（从 renderer 发来）
ipcMain.on('p2p-signal', (event, data) => {
  signalOffer = data
  console.log('DSH Desktop: SDP signal received')
})

// IPC: 新连接
ipcMain.on('p2p-connection', (event, { peerId, type }) => {
  connectedPhones[peerId] = { type, connectedAt: new Date() }
  console.log(`DSH Desktop: Phone connected: ${peerId}`)
  if (mainWindow) mainWindow.webContents.send('p2p-status', { peerId, connected: Object.keys(connectedPhones) })
})

// IPC: 断开
ipcMain.on('p2p-disconnected', (event, connId) => {
  delete connectedPhones[connId]
  console.log(`DSH Desktop: Phone disconnected: ${connId}`)
  if (mainWindow) mainWindow.webContents.send('p2p-status', { peerId: store.get('peerId'), connected: Object.keys(connectedPhones) })
})

// IPC: HTTP 请求代理
ipcMain.on('p2p-http-request', (event, { requestId, method, path: reqPath, headers, body }) => {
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
      if (p2pBridge) {
        p2pBridge.webContents.send('p2p-http-response', {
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
        requestId,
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

// ====== mDNS 服务发现（让手机自动发现桌面端） ======

function startMDNS() {
  try {
    const mdns = require('multicast-dns')()
    const port = store.get('port')
    const lanIp = getLanIp()
    const name = 'DSH Desktop'

    function announce() {
      try {
        mdns.response({
          answers: [
            { name: 'dsh-desktop.local', type: 'A', ttl: 300, data: lanIp },
          ],
          additionals: [
            { name: '_dsh._tcp.local', type: 'PTR', ttl: 300, data: 'dsh-desktop._dsh._tcp.local' },
            { name: 'dsh-desktop._dsh._tcp.local', type: 'SRV', ttl: 300, data: { priority: 10, weight: 0, port, target: 'dsh-desktop.local' } },
            { name: 'dsh-desktop._dsh._tcp.local', type: 'TXT', ttl: 300, data: Buffer.from(`name=${name}`) },
          ],
        })
      } catch(e) {}
    }

    announce()
    const interval = setInterval(announce, 30000)
    console.log(`DSH Desktop: mDNS advertising ${lanIp}:${port}`)

    app.on('before-quit', () => { clearInterval(interval); try { mdns.destroy() } catch(e) {} })
  } catch (err) {
    console.log('DSH Desktop: mDNS init failed:', err.message)
  }
}

// ====== 内置 PeerJS 信令服务器（嵌入在进程中，非独立进程） ======

function startPeerServer(port = 9000) {
  try {
    const { PeerServer } = require('peer')
    let httpServer = null
    PeerServer({ port, path: '/peerjs' }, (server) => { httpServer = server })
    peerServerPort = port
    console.log(`DSH Desktop: PeerJS signaling server started on port ${port}`)
    store.set('peerServerPort', port)
    app.on('before-quit', () => { try { httpServer && httpServer.close() } catch(e) {} })
  } catch (err) {
    console.log('DSH Desktop: PeerJS server init failed:', err.message)
  }
}

// ====== LAN 端口代理（让手机能连上 DSH） ======

function getLanIp() {
    const os = require('os')
    const ifaces = os.networkInterfaces()
    const prefer = ['WLAN', 'Wi-Fi', 'WiFi', '以太网', 'Ethernet']
    // 先找 WiFi
    for (const pref of prefer) {
      for (const name of Object.keys(ifaces)) {
        if (name.includes(pref)) {
          for (const iface of ifaces[name]) {
            if (iface.family === 'IPv4' && !iface.internal) {
              // 跳过虚拟网卡（169.254.x.x 和 192.168.56.x 等）
              if (iface.address.startsWith('169.254') || iface.address.startsWith('192.168.56')) continue
              return iface.address
            }
          }
        }
      }
    }
    // 兜底：找第一个非 internal 的 IPv4
    for (const name of Object.keys(ifaces)) {
      for (const iface of ifaces[name]) {
        if (iface.family === 'IPv4' && !iface.internal && !iface.address.startsWith('169.254') && !iface.address.startsWith('192.168.56')) {
          return iface.address
        }
      }
    }
    return '127.0.0.1'
  }

function startLanProxy() {
  try {
    const lanIp = getLanIp()
    if (lanIp === '127.0.0.1') return
    const targetPort = store.get('port')

    const http = require('http')
    const server = http.createServer((req, res) => {
      // 把所有暴露局域网 IP 的头都改写成 127.0.0.1，让 DSH 信任检查放行
      const headers = { ...req.headers }
      headers.host = '127.0.0.1:' + targetPort
      if (headers.origin) headers.origin = headers.origin.replace(/^https?:\/\/[^/]+/, 'http://127.0.0.1:' + targetPort)
      if (headers.referer) headers.referer = headers.referer.replace(/^https?:\/\/[^/]+/, 'http://127.0.0.1:' + targetPort)
      const options = {
        hostname: '127.0.0.1',
        port: targetPort,
        path: req.url,
        method: req.method,
        headers,
      }
      const proxyReq = http.request(options, (proxyRes) => {
        res.writeHead(proxyRes.statusCode, proxyRes.headers)
        proxyRes.pipe(res)
      })
      proxyReq.on('error', () => { res.statusCode = 502; res.end() })
      req.pipe(proxyReq)
    })

    server.on('upgrade', (req, socket, head) => {
      const proxySocket = require('net').connect(targetPort, '127.0.0.1', () => {
        const origin = req.headers.origin
          ? req.headers.origin.replace(/^https?:\/\/[^/]+/, 'http://127.0.0.1:' + targetPort)
          : 'http://127.0.0.1:' + targetPort
        const lines = [
          'GET ' + req.url + ' HTTP/1.1',
          'Host: 127.0.0.1:' + targetPort,
          'Upgrade: websocket',
          'Connection: Upgrade',
          'Sec-WebSocket-Key: ' + req.headers['sec-websocket-key'],
          'Sec-WebSocket-Version: ' + req.headers['sec-websocket-version'],
          'Origin: ' + origin,
          '',
        ].join('\r\n')
        proxySocket.write(lines + '\r\n')
        if (head.length > 0) proxySocket.write(head)
        proxySocket.pipe(socket).pipe(proxySocket)
      })
      proxySocket.on('error', () => socket.end())
      socket.on('error', () => proxySocket.end())
    })

    // 必须放在 listen() 之前注册：EADDRINUSE 是异步 error 事件，
    // 不注册处理器就会抛 Uncaught Exception 崩溃。
    server.on('error', (err) => {
      if (err.code === 'EADDRINUSE') {
        console.log(`DSH Desktop: LAN proxy already running on ${lanIp}:${targetPort}, reusing existing`)
      } else {
        console.log('DSH Desktop: LAN proxy error:', err.code || err.message)
      }
    })

    server.listen(targetPort, lanIp, () => {
      console.log(`DSH Desktop: LAN proxy on ${lanIp}:${targetPort}`)
    })
    app.on('before-quit', () => { try { server.close() } catch(e) {} })
  } catch (err) {
    console.log('DSH Desktop: LAN proxy failed:', err.message)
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
    // 获取 LAN IP 用于绑定
    const os = require('os')
    const ifaces = os.networkInterfaces()
    let lanIp = '127.0.0.1'
    for (const name of Object.keys(ifaces)) {
      for (const iface of ifaces[name]) {
        if (iface.family === 'IPv4' && !iface.internal && !name.includes('VirtualBox') && !name.includes('VMware')) {
          lanIp = iface.address
          break
        }
      }
      if (lanIp !== '127.0.0.1') break
    }
    const args = ['--profile', 'web', '--trusted-host', lanIp]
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
  const port = store.get('port')
  const lanIp = getLanIp()
  const localUrl = `http://${lanIp}:${port}`

  const connWin = new BrowserWindow({
    width: 480,
    height: 620,
    resizable: false,
    title: t('conn_title'),
    webPreferences: { nodeIntegration: true, contextIsolation: false },
    parent: mainWindow,
  })

  connWin.loadFile(path.join(__dirname, 'connection.html'), {
    query: {
      peerId,
      lanUrl: localUrl,
      lang,
    },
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

  Menu.setApplicationMenu(buildMenu())

  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    shell.openExternal(url)
    return { action: 'deny' }
  })

  createTray()
}

function buildMenu() {
  return Menu.buildFromTemplate([
    {
      label: t('menu_dsh'),
      submenu: [
        { label: t('menu_remote_connection'), accelerator: 'CmdOrCtrl+R', click: () => createConnectionWindow() },
        { type: 'separator' },
        { label: t('menu_restart_server'), accelerator: 'CmdOrCtrl+Shift+R', click: () => restartDsh() },
        { type: 'separator' },
        { label: t('menu_quit'), accelerator: 'CmdOrCtrl+Q', click: () => app.quit() },
      ],
    },
    {
      label: t('menu_edit'),
      submenu: [
        { role: 'undo', label: t('menu_undo') }, { role: 'redo', label: t('menu_redo') },
        { type: 'separator' },
        { role: 'cut', label: t('menu_cut') }, { role: 'copy', label: t('menu_copy') },
        { role: 'paste', label: t('menu_paste') }, { role: 'selectAll', label: t('menu_select_all') },
      ],
    },
    {
      label: t('menu_view'),
      submenu: [
        { role: 'toggleDevTools', label: t('menu_devtools') },
        { type: 'separator' },
        { role: 'zoomIn', label: t('menu_zoom_in') }, { role: 'zoomOut', label: t('menu_zoom_out') },
        { role: 'resetZoom', label: t('menu_reset_zoom') },
        { type: 'separator' },
        { role: 'togglefullscreen', label: t('menu_fullscreen') },
      ],
    },
    {
      label: t('menu_language'),
      submenu: [
        {
          label: t('menu_lang_zh'), type: 'radio', checked: lang === 'zh',
          click: () => { setLang('zh'); rebuildMenu() },
        },
        {
          label: t('menu_lang_en'), type: 'radio', checked: lang === 'en',
          click: () => { setLang('en'); rebuildMenu() },
        },
      ],
    },
    {
      label: t('menu_help'),
      submenu: [
        {
          label: t('menu_about'),
          click: () => {
            dialog.showMessageBox(mainWindow, {
              type: 'info', title: t('about_title'),
              message: t('about_message'), detail: t('about_detail'),
            })
          },
        },
      ],
    },
  ])
}

function rebuildMenu() {
  Menu.setApplicationMenu(buildMenu())
  if (tray) {
    tray.setContextMenu(Menu.buildFromTemplate([
      { label: t('tray_show'), click: () => { if (mainWindow) { mainWindow.show(); mainWindow.focus() } } },
      { label: t('tray_remote'), click: () => createConnectionWindow() },
      { type: 'separator' },
      { label: t('tray_quit'), click: () => { isQuitting = true; app.quit() } },
    ]))
  }
}

function createTray() {
  tray = new Tray(nativeImage.createEmpty())
  tray.setToolTip(t('app_title'))
  rebuildMenu()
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

  // 启动 LAN 端口代理（让手机能连上 DSH）
  startLanProxy()

  // 启动 mDNS 服务发现（手机自动发现桌面端）
  startMDNS()

  // 启动 HTTP 信令端点（用于手机交换 SDP）
  startSignalEndpoint()

  // 启动 simple-peer 桥接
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