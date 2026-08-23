// dshd White 第二信道进程 (电脑端) — 与 DSH 对话隧道完全独立
// 职责:
//   1. 连 White 隧道口, REGISTER 一个独立 peerId (dsh-mobbox)
//   2. 手机 PEER 到该 peer → 收 JSON 行 (op: cwd/put/list/get)
//   3. 每个会话的 cwd 下自动创建 .filebox/, 目录监听新文件 → 推送手机接收栏
// 协议: 复用帧多路复用 [len:4BE][type:1][connId:3BE][payload]
//   OPEN 后 payload 按 UTF-8 行分隔的 JSON 处理
// 依赖: 本机 DSH API (http://127.0.0.1:3080/api/) 查 session.list 拿 cwd
'use strict';
const net = require('net');
const http = require('http');
const fs = require('fs');
const path = require('path');

const WHITE_HOST = process.env.WHITE_HOST || '111.229.224.168';
const TUNNEL_PORT = parseInt(process.env.WHITE_FILEBOX_PORT || '8086', 10); // 第二信道 文件盒
const TOKEN = process.env.WHITE_TUNNEL_TOKEN || 'dshd-white-tun-2026';
const ACCESS_TOKEN = process.env.WHITE_ACCESS_TOKEN || null; // Red 动态 token
const PEER = process.env.PEER_ID || 'dsh-mobbox';
const DSH_API = process.env.DSH_API || 'http://127.0.0.1:3080/api/';
const FILEBOX = '.filebox';

const sock = new net.Socket();
sock.setNoDelay(true);
let authed = false;
let authBuf = Buffer.alloc(0);
let frameBuf = Buffer.alloc(0);
let dataLastRx = Date.now(); // 数据信道保活: 收到任何帧/PONG 都更新
const PING_INTERVAL = 10 * 1000;  // 每 10s 发 type4 PING
const STALE_TIMEOUT = 35 * 1000;  // 35s 无任何数据 → 判定半死, 强制重连
const clients = new Map(); // connId -> { send(msg) }

function log(m) { console.log(`[filebox] ${new Date().toISOString()} ${m}`) }

// ===== White 隧道帧协议 =====
function frame(type, connId, payload) {
  const head = Buffer.alloc(8);
  head.writeUInt32BE(4 + payload.length, 0);
  head[4] = type;
  head.writeUIntBE(connId, 5, 3);
  return Buffer.concat([head, payload]);
}

function connect() {
  sock.connect(TUNNEL_PORT, WHITE_HOST, () => {
    const tok = ACCESS_TOKEN ? ' ' + ACCESS_TOKEN : '';
    log(`连接 White 隧道 ${WHITE_HOST}:${TUNNEL_PORT}, 注册 ${PEER}${tok ? ' (带token)' : ''}`);
    sock.write(`REGISTER ${PEER}${tok}\r\n`);
  });
}

sock.on('data', (chunk) => {
  if (!authed) {
    authBuf = Buffer.concat([authBuf, chunk]);
    const idx = authBuf.indexOf('\n');
    if (idx === -1) return;
    const line = authBuf.slice(0, idx).toString('utf8').trim();
    if (line === 'OK') { authed = true; log('注册成功'); }
    else {
      // 注册被拒不自杀 (否则 Red 拉起→又被拒→又自杀 = 死循环); 销毁 socket 触发 5s 重连
      log('注册被拒: ' + line + ', 5s 后重连');
      try { sock.destroy(); } catch (e) {}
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
  if (type === 5) { // 数据信道 PONG (保活确认)
    dataLastRx = Date.now();
    return;
  }
  if (type === 1) { // OPEN
    const c = { buf: Buffer.alloc(0), alive: true };
    clients.set(connId, c);
  } else if (type === 2) { // DATA
    const c = clients.get(connId);
    if (!c) return;
    c.buf = Buffer.concat([c.buf, payload]);
    let idx;
    while ((idx = c.buf.indexOf('\n')) !== -1) {
      const line = c.buf.slice(0, idx).toString('utf8').trim();
      c.buf = c.buf.slice(idx + 1);
      if (line) handleLine(connId, c, line);
    }
  } else if (type === 3) { // CLOSE
    const c = clients.get(connId);
    if (c) { c.alive = false; clients.delete(connId); }
  }
}

// ===== 应用协议 =====
async function handleLine(connId, c, line) {
  let msg;
  try { msg = JSON.parse(line) } catch (e) { send(connId, { err: 'bad-json' }); return }
  const op = msg.op;
  log(`收到 op=${op} (connId=${connId})`);
  try {
    if (op === 'ping') {
      send(connId, { ok: true, pong: true, ts: Date.now() });
    } else if (op === 'session.identify') {
      // 按标题匹配会话 (子会话 DOM 只显示标题): 返回 sessionId + cwd
      const title = String(msg.title || '').trim();
      const hit = await identifyByTitle(title);
      if (hit) send(connId, { ok: true, sessionId: hit.sessionId, cwd: hit.cwd, title: hit.title });
      else send(connId, { err: 'no-session-match', title });
    } else if (op === 'session.cwd') {
      const cwd = await getSessionCwd(msg.sessionId);
      send(connId, { ok: true, cwd });
    } else if (op === 'put') {
      // 上传: 写入 <cwd>/.filebox/<name>
      const cwd = await getSessionCwd(msg.sessionId);
      const box = await ensureFilebox(cwd);
      const name = sanitizeName(msg.name || 'unnamed');
      const data = Buffer.from(msg.data || '', 'base64');
      fs.writeFileSync(path.join(box, name), data);
      log(`上传 ${cwd} → ${name} (${data.length}B)`);
      send(connId, { ok: true, name, size: data.length });
      notifyFileboxNew(msg.sessionId, cwd, name);
    } else if (op === 'list') {
      const cwd = await getSessionCwd(msg.sessionId);
      const box = await ensureFilebox(cwd);
      const items = fs.readdirSync(box).filter(f => !f.startsWith('.')).map(f => {
        const st = fs.statSync(path.join(box, f));
        return { name: f, size: st.size, mtime: st.mtimeMs };
      });
      send(connId, { ok: true, items });
    } else if (op === 'get') {
      const cwd = await getSessionCwd(msg.sessionId);
      const box = await ensureFilebox(cwd);
      const name = sanitizeName(msg.name || '');
      const p = path.join(box, name);
      if (!fs.existsSync(p)) { send(connId, { err: 'not-found' }); return }
      const data = fs.readFileSync(p);
      send(connId, { ok: true, name, data: data.toString('base64'), size: data.length });
    } else {
      send(connId, { err: 'unknown-op', op });
    }
  } catch (e) {
    send(connId, { err: e.message });
  }
}

function send(connId, obj) {
  const c = clients.get(connId);
  if (!c || !c.alive || sock.destroyed) return;
  const line = Buffer.from(JSON.stringify(obj) + '\n', 'utf8');
  sock.write(frame(2, connId, line));
}

// ===== DSH API (本机) =====
let sessionCache = new Map(); // sessionId -> cwd
let sessionCacheTs = 0;

function callApi(method, payload) {
  return new Promise((resolve, reject) => {
    const url = DSH_API.replace(/\/+$/, '') + '/' + method;
    const body = JSON.stringify({ type: 'client-request', rpcId: 'fb-' + Date.now() + '-' + Math.random().toString(36).slice(2, 8), method, payload });
    const req = http.request(url, { method: 'POST', headers: { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(body) } }, (res) => {
      let d = '';
      res.on('data', c => d += c);
      res.on('end', () => {
        try { resolve(JSON.parse(d)) } catch (e) { reject(new Error('bad api response')) }
      });
    });
    req.on('error', reject);
    req.end(body);
  });
}

async function refreshSessions() {
  const r = await callApi('session.list', {});
  if (r && r.result && r.result.ok) {
    const list = r.result.value.items || [];
    for (const s of list) {
      if (s.sessionId && s.cwd) sessionCache.set(s.sessionId, s.cwd);
    }
    sessionTitles = new Map();
    for (const s of list) {
      if (s.sessionId) {
        const t = (s.projections && s.projections.values && s.projections.values.title) || '';
        if (t) sessionTitles.set(s.sessionId, String(t));
      }
    }
  }
  sessionCacheTs = Date.now();
}

let sessionTitles = new Map(); // sessionId -> title

async function identifyByTitle(title) {
  if (!title) return null;
  if (Date.now() - sessionCacheTs > 10000) await refreshSessions();
  // 1. 精确匹配标题
  for (const [sid, t] of sessionTitles) {
    if (t === title) return { sessionId: sid, cwd: sessionCache.get(sid), title: t };
  }
  // 2. 前缀匹配 (DOM 标题可能被截断, 如 "这是一个长程开发任务，在完 (6)" 可能截为部分)
  for (const [sid, t] of sessionTitles) {
    if (t.startsWith(title) || title.startsWith(t)) return { sessionId: sid, cwd: sessionCache.get(sid), title: t };
  }
  // 3. 去掉尾部分号/括号后匹配
  const bare = title.replace(/\(.*?\)|[,，].*$|\s+$/g, '').trim();
  if (bare && bare !== title) {
    for (const [sid, t] of sessionTitles) {
      if (t.startsWith(bare)) return { sessionId: sid, cwd: sessionCache.get(sid), title: t };
    }
  }
  return null;
}

async function getSessionCwd(sessionId) {
  if (!sessionCache.has(sessionId) || Date.now() - sessionCacheTs > 10000) {
    await refreshSessions();
  }
  const cwd = sessionCache.get(sessionId);
  if (!cwd) throw new Error('session 无 cwd: ' + sessionId);
  return cwd;
}

async function ensureFilebox(cwd) {
  const box = path.join(cwd, FILEBOX);
  fs.mkdirSync(box, { recursive: true });
  return box;
}

function sanitizeName(name) {
  return name.replace(/[\\/:*?"<>|]/g, '_').replace(/^\.+/, '').slice(0, 200) || 'unnamed';
}

// ===== 目录监听: .filebox/ 新文件 → 推送所有手机 =====
const watched = new Set();

function watchFilebox(cwd) {
  const box = path.join(cwd, FILEBOX);
  if (watched.has(box)) return;
  try { fs.mkdirSync(box, { recursive: true }) } catch (e) {}
  try {
    fs.watch(box, (eventType, filename) => {
      if (!filename) return;
      const name = String(filename);
      if (name.startsWith('.')) return;
      if (eventType === 'rename') {
        const p = path.join(box, name);
        if (fs.existsSync(p)) {
          log(`检测到新文件 ${box}/${name}`);
          notifyFileboxNew(null, cwd, name);
        }
      }
    });
    watched.add(box);
  } catch (e) {
    log('watch 失败: ' + e.message);
  }
}

function notifyFileboxNew(sessionId, cwd, name) {
  // 推送给所有已连接手机
  for (const [connId, c] of clients) {
    if (!c.alive) continue;
    send(connId, { event: 'filebox.new', sessionId, cwd, name, ts: Date.now() });
  }
}

// 定期同步会话列表 (拿新会话的 cwd 并开始监听其 filebox)
setInterval(async () => {
  try {
    await refreshSessions();
    for (const [sid, cwd] of sessionCache) {
      watchFilebox(cwd);
    }
  } catch (e) { log('同步会话失败: ' + e.message) }
}, 15000);
refreshSessions().catch(e => log('初始会话同步失败: ' + e.message));

sock.on('close', () => { log('断开, 5s 后重连'); setTimeout(() => { authed = false; authBuf = Buffer.alloc(0); frameBuf = Buffer.alloc(0); connect(); }, 5000); });
sock.on('error', (e) => log('错误: ' + e.message));

// 数据信道保活: 每 10s 发 type4 PING; 35s 无任何数据 → 判定半死 (如静默断网), 销毁 socket 触发重连
setInterval(() => {
  if (!authed) return;
  if (Date.now() - dataLastRx > STALE_TIMEOUT) {
    log(`第二信道 ${STALE_TIMEOUT / 1000}s 无数据, 判定半死, 强制重连`);
    try { sock.destroy(); } catch (e) {}
    return;
  }
  try { sock.write(frame(4, 0, Buffer.alloc(0))); } catch (e) {}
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
