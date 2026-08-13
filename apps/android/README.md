# DSH Mobile — DeepSeek Harness 手机版

Android 原生 App，通过 WebView 或 P2P 远程连接访问 DeepSeek Harness。

---

## 安装

### 方法一：USB 安装（推荐）

```bash
adb install apps/android/build/apk/app-debug.apk
```

### 方法二：复制 APK 到手机安装

直接复制 `apps/android/build/apk/app-debug.apk` 到手机上，点击安装。

---

## 使用说明

### 首次使用

打开 App 后进入连接界面，选择连接方式：

| 方式 | 适用场景 | 操作 |
|------|---------|------|
| **P2P 连接码** | 手机不在同一 WiFi（4G/5G） | 输入桌面端显示的连接码 `dsh-XXXX`，点击 P2P 连接 |
| **局域网直连** | 手机和电脑在同一 WiFi | 输入电脑的局域网 IP 和端口（默认 3080） |
| **扫码连接** | 有摄像头 | 扫描桌面端远程连接面板的二维码 |

### 连接成功后

- 自动进入 DSH Web UI 界面
- 所有操作和浏览器上一样
- 顶部状态栏显示连接状态
- 左上角菜单按钮提供：重新加载、新建连接、断开等操作

### 自动重连

P2P 连接码会保存在手机上，下次打开 App 自动重连，无需再次输入。

---

## 连接原理

### P2P 远程连接

```
手机 App ── PeerJS 信令服务器 (0.peerjs.com) ── 桌面端
    │                                                   │
    │  信令服务器交换 SDP 后，建立 P2P 数据通道           │
    │══════════════ WebRTC 数据通道 ════════════════════│
    │                                                   │
    │  HTTP 请求 ──────────→  代理到 localhost:3080      │
    │  ←── HTTP 响应 ──────  返回结果                    │
```

- 连接建立后，数据走 P2P 直连，不经过中间服务器
- 使用 Google 公共 STUN 服务器进行 NAT 穿透
- 不需要公网 IP，不需要端口转发

### 局域网直连

手机直接通过 HTTP 访问电脑的 DSH 服务，和浏览器打开一样。

---

## 目录结构

```
apps/android/
├── app/src/main/java/com/dsh/mobile/
│   ├── MainActivity.java          # 主界面（WebView）
│   ├── ConnectActivity.java       # 连接界面（输入码 + 扫码 + LAN）
│   ├── P2PConnectionManager.java  # P2P 连接管理器 + 本地 HTTP 代理
│   ├── SettingsActivity.java      # 设置页面
│   ├── WebAppInterface.java       # JavaScript 桥接
│   └── ConnectionManager.java     # 连接状态管理
├── app/src/main/res/
│   ├── layout/                    # 布局文件
│   ├── values/                    # 中文字符串
│   ├── values-en/                 # 英文字符串
│   └── ...
├── build/apk/app-debug.apk        # 构建产物
└── build-apk-aapt.ps1             # 构建脚本
```

---

## 构建 APK

```bash
cd apps/android
./build-apk-aapt.ps1
```

APK 输出：`build/apk/app-debug.apk`

---

## 常见问题

**Q: P2P 连接不上？**
A: 确保手机和电脑都能访问互联网（信令服务器需要）。连接建立后不需要网络。

**Q: 扫码功能不能用？**
A: 当前版本扫码功能已预留，部分设备可能需要安装二维码扫描应用。

**Q: 连接后页面空白？**
A: 尝试点击左上角菜单 → 重新加载。如果持续失败，检查桌面端 DSH 是否正常运行。