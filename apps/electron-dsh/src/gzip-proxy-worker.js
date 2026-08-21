// dshd Red 辅助 — DSH gzip 反向代理 (方案2': 隧道带宽优化)
// 作用: 监听 127.0.0.1:3081, 把 HTTP 请求转发到 127.0.0.1:3080 (DSH),
//       响应体 gzip 压缩后返回 —— 经 White 3M 隧道时流量减少 5~10 倍。
// 注意:
//   - 只对 HTTP/1.1 非 Upgrade 请求做 gzip (Accept-Encoding 含 gzip 时)
//   - WebSocket 升级 (Connection: Upgrade) 原样透传, 不做压缩 (WS 自身处理)
//   - 隧道客户端 (dsh-mob3080) 把 LOCAL_PORT 指到 3081 即生效
'use strict';
const http = require('http');
const zlib = require('zlib');
const crypto = require('crypto');

const WS_GUID = '258EAFA5-E914-47DA-95CA-C5AB0DC85B11';
function computeAccept(key) {
  return crypto.createHash('sha1').update(key + WS_GUID).digest('base64');
}

const UPSTREAM = { host: '127.0.0.1', port: parseInt(process.env.DSH_PORT || '3080', 10) };
const LISTEN_PORT = parseInt(process.env.LISTEN_PORT || '3081', 10);

const server = http.createServer((req, res) => {
  const proxyReq = http.request({
    host: UPSTREAM.host,
    port: UPSTREAM.port,
    method: req.method,
    path: req.url,
    headers: req.headers,
  }, (proxyRes) => {
    const isUpgrade = (req.headers.connection || '').toLowerCase().includes('upgrade')
      || (req.headers.upgrade !== undefined);
    const acceptsGzip = (req.headers['accept-encoding'] || '').includes('gzip');
    // 只压缩 API 响应 (大 JSON, 长对话历史等); 静态资源 (JS/CSS/HTML) 直通 —
    // 静态资源并发加载时 gzip 流式压缩会偶发 chunked 不完整 (ERR_INCOMPLETE_CHUNKED_ENCODING)
    const isApi = req.url.startsWith('/api/');
    const skipCompress = isUpgrade
      || !isApi
      || req.method === 'HEAD'
      || proxyRes.statusCode === 204
      || proxyRes.statusCode === 304;

    if (!skipCompress && acceptsGzip) {
      // gzip 压缩响应 (流式, 不缓冲整个 body)
      const gzip = zlib.createGzip({ level: 6 });
      const headers = { ...proxyRes.headers };
      delete headers['content-length'];      // 压缩后长度未知, 交给 chunked
      delete headers['content-encoding'];
      delete headers['etag'];                // 实体已变, 旧 etag 无意义
      headers['content-encoding'] = 'gzip';
      headers['vary'] = (headers['vary'] ? headers['vary'] + ', ' : '') + 'Accept-Encoding';
      res.writeHead(proxyRes.statusCode, headers);
      proxyRes.pipe(gzip).pipe(res);
    } else {
      // 不压缩: 原样转发
      res.writeHead(proxyRes.statusCode, proxyRes.headers);
      proxyRes.pipe(res);
    }
  });

  proxyReq.on('error', (e) => {
    res.writeHead(502, { 'Content-Type': 'text/plain; charset=utf-8' });
    res.end('DSH 上游不可达: ' + e.message);
  });

  if (req.method === 'POST' || req.method === 'PUT' || req.method === 'PATCH') {
    req.pipe(proxyReq);
  } else {
    proxyReq.end();
  }
});

server.listen(LISTEN_PORT, '127.0.0.1', () => {
  console.log(`[gzip-proxy] 监听 127.0.0.1:${LISTEN_PORT} → DSH ${UPSTREAM.host}:${UPSTREAM.port} (响应 gzip 压缩)`);
});

// ===== WebSocket 升级透传 (DSH 的 events.mux/host 流式推送靠它, 必须原样转发, 不能压缩) =====
server.on('upgrade', (req, socket, head) => {
  const proxyReq = http.request({
    host: UPSTREAM.host,
    port: UPSTREAM.port,
    method: req.method,
    path: req.url,
    headers: req.headers,
  });
  proxyReq.on('upgrade', (res, proxySocket, proxyHead) => {
    // 原样转发上游的完整 101 响应头 (自己重造会丢头, 导致手机 WS 握手不完整而超时)
    const statusLine = 'HTTP/1.1 ' + res.statusCode + ' ' + res.statusMessage + '\r\n';
    let headerText = statusLine;
    for (const [k, v] of Object.entries(res.headers)) {
      if (Array.isArray(v)) { for (const vv of v) headerText += k + ': ' + vv + '\r\n' }
      else headerText += k + ': ' + v + '\r\n'
    }
    headerText += '\r\n';
    socket.write(headerText);
    if (proxyHead && proxyHead.length) socket.write(proxyHead);
    if (head && head.length) proxySocket.write(head);
    proxySocket.pipe(socket);
    socket.pipe(proxySocket);
    proxySocket.on('error', () => { try { socket.destroy(); } catch (e) {} });
    socket.on('error', () => { try { proxySocket.destroy(); } catch (e) {} });
    proxySocket.on('close', () => { try { socket.destroy(); } catch (e) {} });
    socket.on('close', () => { try { proxySocket.destroy(); } catch (e) {} });
  });
  proxyReq.on('error', () => { try { socket.destroy(); } catch (e) {} });
  proxyReq.end();
});
