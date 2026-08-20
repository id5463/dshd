# dshd Brown — 离线预装快照

本目录是 dshd Brown（棕，离线预装版）的运行时快照，随安装包一并分发。
首次启动时，若用户 DSH_HOME 尚无配置，dshd 会从本目录搭建可用的 DSH 环境，全程不联网。

## 结构

- `node/` — 固定版本的 Node.js runtime（node.exe，v22.14.0 win-x64）。
- `dsh/` — DeepSeek Harness 完整依赖闭包（`@deepseek-ai/dsh` 及其全部运行时依赖，`npm install --omit=dev` 产物）。
  启动时 DSH 自动从该闭包维护 `$DSH_HOME/profiles/node_modules` 符号链接池，profile 的 bundles 无需 pnpm 安装。
- `profile/web/` — web profile 模板（bundles: dsh-base + dsh-web-app）。
- `settings.yaml` — 初始 settings 模板（不含任何 API 密钥）。
- `yellow/` — dshd Yellow 数据根骨架（空台账 installed.json）。

## 版本

- dshd Brown 快照格式: 1
- DSH: 0.1.0-rc.7
- Node: v22.14.0

## 发布

- 许可证: 见各组件 LICENSE（Node.js MIT / DSH MIT / dshd MIT）。
- 本快照不包含任何密钥、凭证或用户会话数据。
