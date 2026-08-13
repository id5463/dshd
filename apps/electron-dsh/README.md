# DSH Desktop — DeepSeek Harness 桌面版

原生 Electron 桌面应用，包装 DeepSeek Harness Web UI，支持自动启动 DSH 服务器和手机远程连接。

---

## 快速开始

### 启动

**桌面快捷方式：** 双击 `DSH Desktop.lnk`

**命令行启动：**
```bash
cd apps/electron-dsh
npm start
```

### 首次使用

1. 双击桌面图标启动
2. 程序会自动检测 DSH 是否在运行：
   - 如果已在运行 → 直接连接
   - 如果未运行 → 自动启动 `dsh --profile web`
3. 等待几秒，DSH Web UI 加载完成即可使用

---

## 功能说明

### 主界面

- **DSH Web UI**：完整的 DeepSeek Harness 界面，和浏览器打开一样
- **自动启动**：不需要手动敲 `dsh --profile web`，打开即用
- **系统托盘**：关闭窗口不会退出，后台托盘运行

### 远程连接（手机 App）

通过菜单栏 `DSH Desktop → 远程连接`（快捷键 `Ctrl+R`）打开连接面板：

| 功能 | 说明 |
|------|------|
| **连接码** | 桌面端生成唯一连接码（如 `dsh-ABCD`） |
| **二维码** | 手机 App 扫码直接连接 |
| **局域网地址** | 同一 WiFi 下直接输入 IP 连接 |
| **实时状态** | 面板显示已连接的设备数量 |

**原理：** 使用 PeerJS（基于 WebRTC）建立 P2P 数据通道，手机 App 通过该通道远程访问桌面端的 DSH 服务。不需要公网 IP，不需要端口转发，不需要注册账号。

### 语言切换

菜单栏 `语言 → 中文 / English` 即时切换，无需重启。

### 快捷键

| 快捷键 | 功能 |
|--------|------|
| `Ctrl+R` | 打开远程连接面板 |
| `Ctrl+Shift+R` | 重启 DSH 服务器 |
| `Ctrl+Q` | 退出 |
| `F11` | 全屏 |
| `Ctrl+Shift+I` | 开发者工具 |

---

## 目录结构

```
apps/electron-dsh/
├── src/
│   ├── main.js            # 主进程（窗口管理、菜单、DSH 自动启动、P2P 代理）
│   ├── preload.js         # 预加载脚本
│   ├── locale.js           # 语言包（中文 / English）
│   ├── p2p-bridge.html    # PeerJS 桥接页面（隐藏窗口，处理 WebRTC）
│   ├── connection.html    # 远程连接面板（显示连接码、二维码）
│   ├── loading.html       # 启动加载画面
│   └── error.html         # 连接错误页面
├── package.json
└── README.md
```

---

## 配合 DSH Mobile 使用

1. 桌面端打开 `远程连接`（Ctrl+R）
2. 记下连接码（如 `dsh-ABCD`）
3. 手机上打开 DSH Mobile App
4. 输入连接码，或扫描二维码
5. 连接成功后，手机即可远程使用 DSH

---

## 常见问题

**Q: 启动后显示"无法连接"？**
A: 程序会自动重试。如果持续失败，请手动 `dsh --profile web` 启动后再打开桌面版。

**Q: 手机远程连接不上？**
A: 手机和电脑需要都能访问互联网（用于 PeerJS 信令服务器）。连接建立后数据走 P2P 直连。

**Q: 如何切换语言？**
A: 菜单栏 → `语言 → English`。