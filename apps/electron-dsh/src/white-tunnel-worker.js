// dshd Red — White 隧道子进程 (第一信道 + 第三信道心跳)
// 第一信道: REGISTER <peer> <token> 注册 → 帧多路复用 → 桥接本机 DSH (3080 或 gzip 3081)
// 第三信道: HEART <peer> <token> → PING/PONG 保活 → 30s 无 PONG 判定假死 → 双信道自动重连
// 由 Red 主进程 spawn 运行 (独立进程, 网络栈与 electron 隔离)。
'use strict';
const net = require('net');

const WHITE = process.env.WHITE_HOST || '111.229.224.168';
const PORT = parseInt(process.env.WHITE_TUNNEL_PORT || '8085', 10);        // 第一信道 数据
const HEART_PORT = parseInt(process.env.WHITE_HEART_PORT || '8087', 10);   // 第三信道 心跳
const PEER = (process.env.WHITE_PEER_ID || process.env.PEER_ID || 'dsh-xp645bz8').toLowerCase();
const ACCESS_TOKEN = process.env.WHITE_ACCESS_TOKEN || null; // Red 生成的动态 token
const LOCAL = parseInt(process.env.LOCAL_PORT || '3080', 10);

const PING_INTERVAL = 10 * 1000;   // 每 10s 发一次 PING
const HEART_TIMEOUT = 30 * 1000;   // 30s 无 PONG → 判定假死
const RECONNECT_DELAY = 5 * 1000;  // 断线 5s 后重连

function log(m) { console.log(`[WhiteTunnel] ${new Date().toISOString()} ${m}`) }

// ==================== 第一信道: 数据 ====================
let sock = null;
let authed = false;
let authBuf = Buffer.alloc(0);
let frameBuf = Buffer.alloc(0);
let dataLastRx = Date.now(); // 数据信道保活: 收到任何帧/PONG 都更新
const localConns = new Map();

function makeFrame(type, connId, payload) {
  const head = Buffer.alloc(8);
  head.writeUInt32BE(4 + payload.length, 0);
  head[4] = type;
  head.writeUIntBE(connId, 5, 3);
  return Buffer.concat([head, payload]);
}

function destroyAllConns() {
  for (const c of localConns.values()) { try { c.destroy(); } catch (e) {} }
  localConns.clear();
}

function connect() {
  // 每次重连用全新 socket, 避免复用旧对象残留状态
  try { if (sock) sock.removeAllListeners(); } catch (e) {}
  sock = new net.Socket();
  sock.setNoDelay(true);
  authed = false;
  authBuf = Buffer.alloc(0);
  frameBuf = Buffer.alloc(0);
  destroyAllConns();

  sock.on('data', (chunk) => {
    if (!authed) {
      authBuf = Buffer.concat([authBuf, chunk]);
      const idx = authBuf.indexOf('\n');
      if (idx === -1) return;
      const line = authBuf.slice(0, idx).toString('utf8').trim();
      if (line === 'OK') {
        authed = true;
        log('第一信道注册成功, 等待手机...');
        if (!heartStarted) { heartStarted = true; connectHeart(); }
      } else {
        log('第一信道注册被拒: ' + line);
      }
      const rest = authBuf.slice(idx + 1);
      authBuf = Buffer.alloc(0);
      if (authed && rest.length) processFrames(rest);
    } else {
      processFrames(chunk);
    }
  });

  sock.on('close', () => {
    log('第一信道断开, ' + RECONNECT_DELAY / 1000 + 's 后重连');
    destroyAllConns();
    setTimeout(connect, RECONNECT_DELAY);
  });
  sock.on('error', (e) => log('第一信道错误: ' + e.message));

  sock.connect(PORT, WHITE, () => {
    const tok = ACCESS_TOKEN ? ' ' + ACCESS_TOKEN : '';
    log(`连接 White, REGISTER ${PEER}${tok ? ' (带token)' : ''}`);
    sock.write(`REGISTER ${PEER}${tok}\r\n`);
  });
}

function processFrames(chunk) {
  dataLastRx = Date.now();
  frameBuf = Buffer.concat([frameBuf, chunk]);
  while (frameBuf.length >= 8) {
    const len = frameBuf.readUInt32BE(0);
    if (frameBuf.length < len + 4) return;
    const type = frameBuf[4];
    const connId = frameBuf.readUIntBE(5, 3);
    const payload = frameBuf.slice(8, len + 4);
    frameBuf = frameBuf.slice(len + 4);
    handleFrame(connId, type, payload);
  }
}

function handleFrame(connId, type, payload) {
  if (type === 5) {
    // 数据信道 PONG: 保活确认
    dataLastRx = Date.now();
    return;
  }
  if (type === 1) {
    if (localConns.has(connId)) return;
    const local = new net.Socket();
    localConns.set(connId, local);
    local.setNoDelay(true);
    local.connect(LOCAL, '127.0.0.1', () => {});
    local.on('data', (d) => { if (sock && !sock.destroyed) sock.write(makeFrame(2, connId, d)); });
    const onLocalClose = () => {
      if (sock && !sock.destroyed) sock.write(makeFrame(3, connId, Buffer.alloc(0)));
      if (localConns.get(connId) === local) localConns.delete(connId);
    };
    local.on('close', onLocalClose);
    local.on('error', onLocalClose);
  } else if (type === 2) {
    const local = localConns.get(connId);
    if (local && !local.destroyed) local.write(payload);
  } else if (type === 3) {
    const local = localConns.get(connId);
    if (local) { try { local.destroy(); } catch (e) {} localConns.delete(connId); }
  }
}

// ==================== 第三信道: 心跳 + token ====================
let heartSock = null;
let heartAuthed = false;
let heartBuf = Buffer.alloc(0);
let lastPong = Date.now();
let heartStarted = false;
let pingCount = 0;

function connectHeart() {
  try { if (heartSock) heartSock.removeAllListeners(); } catch (e) {}
  heartSock = new net.Socket();
  heartSock.setNoDelay(true);
  heartAuthed = false;
  heartBuf = Buffer.alloc(0);
  lastPong = Date.now();

  heartSock.on('data', (chunk) => {
    heartBuf = Buffer.concat([heartBuf, chunk]);
    if (!heartAuthed) {
      const i = heartBuf.indexOf('\n');
      if (i === -1) return;
      const line = heartBuf.slice(0, i).toString('utf8').trim();
      if (line === 'OK') {
        heartAuthed = true;
        lastPong = Date.now();
        log('第三信道注册成功, 心跳保活开始');
      } else {
        log('第三信道注册被拒: ' + line);
      }
      heartBuf = heartBuf.slice(i + 1);
    }
    lastPong = Date.now(); // PONG
  });

  heartSock.on('close', () => {
    if (heartAuthed) log('第三信道断开');
    heartAuthed = false;
    setTimeout(connectHeart, RECONNECT_DELAY);
  });
  heartSock.on('error', (e) => log('第三信道错误: ' + e.message));

  heartSock.connect(HEART_PORT, WHITE, () => {
    const tok = ACCESS_TOKEN ? ' ' + ACCESS_TOKEN : '';
    heartSock.write(`HEART ${PEER}${tok}\r\n`);
    log(`第三信道连接 White, HEART ${PEER}${tok ? ' (带token)' : ''}`);
  });
}

// 心跳定时器: 发 PING; 超时判定假死 → 双信道强制重连
setInterval(() => {
  if (!heartAuthed) return;
  pingCount++;
  if (Date.now() - lastPong > HEART_TIMEOUT) {
    log(`第三信道 ${HEART_TIMEOUT / 1000}s 无 PONG, 判定假死, 双信道强制重连`);
    try { heartSock.destroy(); } catch (e) {}
    try { sock.destroy(); } catch (e) {}
    return;
  }
  try { heartSock.write('PING\r\n'); } catch (e) {}
  if (pingCount % 6 === 0) log(`第三信道心跳保活 #${pingCount} (PONG 正常)`);
}, PING_INTERVAL);

// 数据信道保活: 每 10s 发 PING 帧(type 4), 35s 无任何数据 → White 可能重启, 强制重连数据信道
setInterval(() => {
  if (!authed) return;
  if (Date.now() - dataLastRx > 35 * 1000) {
    log('第一信道 35s 无数据, White 可能重启, 强制重连');
    try { sock.destroy(); } catch (e) {}
    return;
  }
  try { sock.write(makeFrame(4, 0, Buffer.alloc(0))); } catch (e) {}
}, PING_INTERVAL);

// 父进程 (Red) 退出时自动退出, 防止孤儿 worker 残留 (孤儿会互相踢 peerId 导致断开循环)
const PARENT_PID = parseInt(process.env.DSH_PARENT_PID || '0', 10)
if (PARENT_PID > 0) {
  const parentWatch = setInterval(() => {
    try { process.kill(PARENT_PID, 0) } catch (e) { clearInterval(parentWatch); process.exit(0) }
  }, 2000)
}

connect();
setInterval(() => {}, 1000);
