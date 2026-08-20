// dshd Red — White 隧道子进程 (第一信道): 连 White 注册 peerId, 转发到本机 DSH 3080
// 由 Red 主进程 spawn 运行 (独立进程, 网络栈与 electron 隔离, 连接可靠)。
// 协议: REGISTER 注册 → 帧多路复用 [len:4BE][type:1][connId:3BE][payload] → 桥接本机 DSH。
'use strict';
const net = require('net');

const WHITE = process.env.WHITE_HOST || '111.229.224.168';
const PORT = parseInt(process.env.WHITE_TUNNEL_PORT || '8085', 10);
const TOKEN = process.env.WHITE_TUNNEL_TOKEN || 'dshd-white-tun-2026';
const PEER = (process.env.WHITE_PEER_ID || process.env.PEER_ID || 'dsh-xp645bz8').toLowerCase();
const ACCESS_TOKEN = process.env.WHITE_ACCESS_TOKEN || null;
const LOCAL = parseInt(process.env.LOCAL_PORT || '3080', 10);

const sock = new net.Socket();
sock.setNoDelay(true);
let authed = false;
let authBuf = Buffer.alloc(0);
let frameBuf = Buffer.alloc(0);
const localConns = new Map();

function log(m) { console.log(`[WhiteTunnel] ${new Date().toISOString()} ${m}`) }

function connect() {
  sock.connect(PORT, WHITE, () => {
    log(`连接 White, 注册 ${PEER}`);
    const regLine = ACCESS_TOKEN
      ? `REGISTER ${PEER} ${TOKEN} ${ACCESS_TOKEN}\r\n`
      : `REGISTER ${PEER} ${TOKEN}\r\n`;
    sock.write(regLine);
  });
}

sock.on('data', (chunk) => {
  if (!authed) {
    authBuf = Buffer.concat([authBuf, chunk]);
    const idx = authBuf.indexOf('\n');
    if (idx === -1) return;
    const line = authBuf.slice(0, idx).toString('utf8').trim();
    if (line === 'OK') { authed = true; log('注册成功'); }
    else { log('注册被拒: ' + line); process.exit(1); }
    const rest = authBuf.slice(idx + 1);
    authBuf = Buffer.alloc(0);
    if (rest.length) processFrames(rest);
  } else {
    processFrames(chunk);
  }
});

function processFrames(chunk) {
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

function makeFrame(type, connId, payload) {
  const head = Buffer.alloc(8);
  head.writeUInt32BE(4 + payload.length, 0);
  head[4] = type;
  head.writeUIntBE(connId, 5, 3);
  return Buffer.concat([head, payload]);
}

function handleFrame(connId, type, payload) {
  if (type === 1) {
    if (localConns.has(connId)) return;
    const local = new net.Socket();
    localConns.set(connId, local);
    local.setNoDelay(true);
    local.connect(LOCAL, '127.0.0.1', () => {});
    local.on('data', (d) => { if (sock && !sock.destroyed) sock.write(makeFrame(2, connId, d)); });
    local.on('close', () => { if (sock && !sock.destroyed) sock.write(makeFrame(3, connId, Buffer.alloc(0))); if (localConns.get(connId) === local) localConns.delete(connId); });
    local.on('error', () => { if (sock && !sock.destroyed) sock.write(makeFrame(3, connId, Buffer.alloc(0))); if (localConns.get(connId) === local) localConns.delete(connId); });
  } else if (type === 2) {
    const local = localConns.get(connId);
    if (local && !local.destroyed) local.write(payload);
  } else if (type === 3) {
    const local = localConns.get(connId);
    if (local) { try { local.destroy(); } catch (e) {} localConns.delete(connId); }
  }
}

sock.on('close', () => { log('断开, 5s 后重连'); setTimeout(() => { authed = false; authBuf = Buffer.alloc(0); connect(); }, 5000); });
sock.on('error', (e) => log('错误: ' + e.message));

// 父进程 (Red) 退出时自动退出, 防止孤儿 worker 残留 (孤儿会互相踢 peerId 导致断开循环)
const PARENT_PID = parseInt(process.env.DSH_PARENT_PID || '0', 10)
if (PARENT_PID > 0) {
  const parentWatch = setInterval(() => {
    try { process.kill(PARENT_PID, 0) } catch (e) { clearInterval(parentWatch); process.exit(0) }
  }, 2000)
}

connect();
setInterval(() => {}, 1000);
