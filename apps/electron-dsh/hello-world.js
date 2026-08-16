// Minimal hello world server on 0.0.0.0:80 for public reachability test
const http = require('http');
const PORT = 80;

const server = http.createServer((req, res) => {
  res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
  res.end('<html><body><h1>Hello World</h1><p>DSH network test - ' + new Date().toISOString() + '</p></body></html>');
});

server.listen(PORT, '0.0.0.0', () => {
  console.log('Hello World server started on 0.0.0.0:' + PORT);
});

process.on('SIGTERM', () => server.close(() => process.exit(0)));
process.on('SIGINT', () => server.close(() => process.exit(0)));
