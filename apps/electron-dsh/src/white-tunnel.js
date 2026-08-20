// dshd Red — White 透明 TCP 隧道客户端（VPN 式，帧多路复用）
// 连 White 隧道口, REGISTER 注册 peerId, 收帧多路复用:
//   帧 [len:4BE][type:1][connId:3BE][payload]  type 1=OPEN 2=DATA 3=CLOSE
//   OPEN/DATA 到达 → 桥接到本机 127.0.0.1:3080 的对应连接
'use strict';

const net = require('net');

let tunnelSocket = null;
let retryTimer = null;
let stopping = false;

function startWhiteTunnel(opts) {
  stopping = false;
  const whitePort = opts.whitePort || 8085;
  const localPort = opts.localPort || 3080;
  const log = (m) => { if (opts.onStatus) opts.onStatus(m); console.log(`[WhiteTunnel] ${m}`) };

  function connect() {
    if (stopping) return;
    log(`连接 White 隧道 ${opts.whiteHost}:${whitePort} …`);
    const sock = new net.Socket();
    tunnelSocket = sock;
    sock.setNoDelay(true);

    let authed = false;
    let authBuf = Buffer.alloc(0);
    let frameBuf = Buffer.alloc(0);
    const localConns = new Map(); // connId -> local socket

    sock.on('connect', () => {
      log('已连接，注册 red');
      // REGISTER <peerId> <cfgToken> [accessToken]: accessToken 是手机 PEER 入口校验用的动态令牌
      const regLine = opts.accessToken
        ? `REGISTER ${(opts.peerId || '').toLowerCase()} ${opts.whiteToken} ${opts.accessToken}\r\n`
        : `REGISTER ${(opts.peerId || '').toLowerCase()} ${opts.whiteToken}\r\n`;
      sock.write(regLine);
    });
    sock.on('error', (e) => { log('连接错误: ' + e.message); });

    sock.on('data', (chunk) => {
      if (!authed) {
        authBuf = Buffer.concat([authBuf, chunk]);
        const idx = authBuf.indexOf('\n');
        if (idx === -1) return;
        const line = authBuf.slice(0, idx).toString('utf8').trim();
        if (line === 'OK') {
          authed = true;
          log('注册成功，隧道已生效');
        } else {
          log('注册被拒: ' + line);
          return;
        }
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

    function handleFrame(connId, type, payload) {
      if (type === 1) {
        // OPEN: 建立本机 DSH 连接
        if (localConns.has(connId)) return;
        const local = new net.Socket();
        localConns.set(connId, local);
        local.setNoDelay(true);
        local.connect(localPort, '127.0.0.1', () => {});
        local.on('data', (d) => {
          if (sock && !sock.destroyed) sock.write(makeFrame(2, connId, d));
        });
        local.on('close', () => {
          if (sock && !sock.destroyed) sock.write(makeFrame(3, connId, Buffer.alloc(0)));
          if (localConns.get(connId) === local) localConns.delete(connId);
        });
        local.on('error', () => {
          if (sock && !sock.destroyed) sock.write(makeFrame(3, connId, Buffer.alloc(0)));
          if (localConns.get(connId) === local) localConns.delete(connId);
        });
      } else if (type === 2) {
        const local = localConns.get(connId);
        if (local && !local.destroyed) local.write(payload);
      } else if (type === 3) {
        const local = localConns.get(connId);
        if (local) { try { local.destroy(); } catch (e) {} localConns.delete(connId); }
      }
    }

    function makeFrame(type, connId, payload) {
      const head = Buffer.alloc(8);
      head.writeUInt32BE(4 + payload.length, 0);
      head[4] = type;
      head.writeUIntBE(connId, 5, 3);
      return Buffer.concat([head, payload]);
    }

    sock.on('close', (hadError) => {
      tunnelSocket = null;
      for (const l of localConns.values()) { try { l.destroy(); } catch (e) {} }
      localConns.clear();
      log('隧道断开 (hadError=' + hadError + ')，重连中…');
      scheduleRetry();
    });
    sock.on('error', (e) => {
      log(`隧道错误: ${e.message}`);
    });
  }

  function scheduleRetry() {
    if (stopping || retryTimer) return;
    retryTimer = setTimeout(() => { retryTimer = null; connect(); }, 5000);
  }

  connect();
  return {
    stop() {
      stopping = true;
      if (retryTimer) { clearTimeout(retryTimer); retryTimer = null; }
      if (tunnelSocket) { try { tunnelSocket.destroy(); } catch (e) {} tunnelSocket = null; }
    },
    isConnected() { return !!(tunnelSocket && !tunnelSocket.destroyed); },
  };
}

// ===== 独立子进程模式 =====
// Red 主进程用 spawn 拉起本文件时, 从环境变量读取隧道参数直接运行。
// 独立 node 进程的网络栈与 electron 主进程隔离, 可避开主进程连不上 White 的问题;
// 生命周期由 Red 管理 (Red 退出时 kill 子进程)。
if (require.main === module) {
  const opts = {
    whiteHost: process.env.WHITE_HOST || '111.229.224.168',
    whitePort: parseInt(process.env.WHITE_PORT || '8085', 10),
    whiteToken: process.env.WHITE_TOKEN || 'dshd-white-tun-2026',
    accessToken: process.env.WHITE_ACCESS_TOKEN || null,
    peerId: process.env.WHITE_PEER_ID || 'dsh-xp645bz8',
    localPort: parseInt(process.env.LOCAL_PORT || '3080', 10),
    onStatus: (m) => console.log(`[WhiteTunnelWorker] ${m}`),
  };
  console.log('[WhiteTunnelWorker] 启动: ' + opts.whiteHost + ':' + opts.whitePort + ' peer=' + opts.peerId);
  startWhiteTunnel(opts);
  // 保持进程存活
  setInterval(() => {}, 1000);
}

module.exports = { startWhiteTunnel };
