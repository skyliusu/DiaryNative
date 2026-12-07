# 拾光 MCP × 超级小爱

## 结论先说

拾光内置的是**本机 Streamable HTTP MCP Server**，不是小爱官方技能 Webhook。

- 原生小爱不能直接填 MCP 地址。
- 超级小爱可以借助支持 HTTP MCP 的模块接入，目前实测路径是 **MiAIPlus**（HyperOS 3+、LSPosed）。
- 接入后，小爱可以把拾光当作一组工具：搜索记忆、列最近记忆、读一条记忆、保存一条记忆。
- 隐私记忆不会通过 MCP 暴露；删除、对话、识记、图片分析都没有暴露。

## 开启服务

1. 打开「设置 → AI 功能 → 小爱 / MCP」。
2. 开启「MCP Server」，允许通知权限。
3. 服务启动后状态会显示「运行中 · 端口 8711」。
4. 记下：
   - 地址：`http://127.0.0.1:8711/mcp`
   - Token：设置页里的访问 Token
   - 协议：`2025-11-25`（默认）或 `2025-06-18`

默认只监听 `127.0.0.1`。同一台手机上的 MiAIPlus 可以直接连接；不需要局域网权限。

如果确实需要另一台设备访问，打开「允许局域网访问」，用设置页显示的 `http://手机局域网IP:8711/mcp`。这条链路没有 TLS，必须保留 Token。

## 接入 MiAIPlus / 超级小爱

前置：HyperOS 3+、LSPosed、超级小爱 8.2.65.4714 或 8.3.30.4420 等 MiAIPlus 支持的版本。

1. 安装并启用 MiAIPlus，作用域包含超级小爱；重启小爱。
2. 打开 MiAIPlus →「插件」→「MCP 插件」→「添加」。
3. 填写：
   - 名称：`拾光`
   - 地址：`http://127.0.0.1:8711/mcp`
   - Token：拾光设置页里的 Token
   - 协议：`2025-11-25`。如果客户端或服务器版本不匹配，再选 `2025-06-18`
4. 保存后点「获取工具」，应看到：
   - `memory_search`：搜索记忆
   - `memory_list`：最近记忆
   - `memory_get`：读取记忆
   - `memory_save`：保存记忆
5. 启用该插件，然后对小爱说：
   - 「用拾光记一下：明天下午三点去看牙医。」
   - 「用拾光找找我上次记的咖啡店。」
   - 「用拾光说说我最近都记了什么。」

## 协议实现范围

服务端已从自写 HTTP/JSON-RPC 层重构为官方 **MCP Kotlin SDK 0.14.0 + Ktor 3.4.3**：

- **协议与会话**：`initialize`、`notifications/initialized`、`tools/list`、`tools/call`、`Mcp-Session-Id`、`MCP-Protocol-Version`、JSON / SSE、超时和会话数量限制全部由 SDK 负责
- **传输**：SDK `mcpStreamableHttp` 挂在 `/mcp`
- **应用侧只保留**：
  - Bearer Token 鉴权（HTTP 401）
  - 4 个记忆工具的注册与参数转换
  - 202 响应 body 清理：SDK 0.14 会返回 4 字节 `null`，而 MiAIPlus 严格要求通知响应为空
  - 本机 / 局域网绑定和前台服务生命周期
- **版本**：客户端请求 `2025-11-25` 或 `2025-06-18` 时由 SDK 严格握手；测试覆盖两个版本
- **限制**：工具执行 55 秒、结果 60 KiB、并发 2 个；鉴权失败仍是 HTTP 401
- **自检**：设置页「测试 MCP 服务」；协议层还有 `McpServerTest` 和官方 SDK 探针

## 连不上怎么排查（按顺序）

1. **服务起来了吗**：拾光「设置 → AI 功能 → 小爱 / MCP」开关默认是关的，先打开；打开后状态应显示「运行中 · 端口 8711」，通知栏应有「拾光 MCP 已开启」。没有通知 = 前台服务没起来（Android 13+ 需允许通知权限）。设置页新增「测试 MCP 服务」，它会直接在应用内走 initialize + tools/list；成功应显示「服务正常：协议 2025-11-25，工具 4 个」。
2. **地址对吗**：手机上 MiAIPlus 用 `http://127.0.0.1:8711/mcp`（`/` 结尾或不带路径也接受）。只有开了「允许局域网访问」才能用 `http://手机IP:8711/mcp`；没开就用局域网 IP 会连接被拒。
3. **Token 对吗**：MiAIPlus 的 Token 字段虽然叫「可选」，但**拾光侧必校验**——留空或抄错一律 401。必须与设置页「访问 Token」完全一致（设置页有「复制接入信息」和「只复制 Token」两个按钮；Token 字段只能填 Token 本身）。
4. **协议选哪边**：两边都只认 `2025-11-25`（默认）和 `2025-06-18`；不一致时握手响应版本对不上，MiAIPlus 会直接停止。
5. **先做应用内自检**：设置页「测试 MCP 服务」成功即代表端口、Token、initialize、tools/list 都正常；失败会直接说明是「服务未启动」「Token 不一致」还是 HTTP 错误。
6. **脱离小爱再自测**：下面的官方 SDK 探针 / curl 能通，再排 MiAIPlus。

## 用官方 SDK 探针自测（PC 或 Termux）

`tools/mcp-probe` 用官方 `@modelcontextprotocol/sdk` 做 initialize → tools/list → tools/call 全链路，可用于验证任何可达地址（本机回环、局域网、模拟器端口转发）：

```bash
cd tools/mcp-probe
npm install
node probe.mjs http://127.0.0.1:8711/mcp <Token>
# 成功输出以 PROBE PASS 结尾；失败会指出卡在哪一步
```

单测里有对应用例 `McpOfficialSdkProbeTest`（本目录缺 `node_modules` 时自动跳过）；`McpServerTest` 覆盖 SDK 的 initialize / 202 空通知 / tools/list / tools/call / 401 / 双协议版本。

## curl 自测

```bash
TOKEN='设置页里的 Token'

curl -s http://127.0.0.1:8711/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'MCP-Protocol-Version: 2025-11-25' \
  -d '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"curl","version":"1"}}}'

curl -s http://127.0.0.1:8711/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}'

curl -s http://127.0.0.1:8711/mcp \
  -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' \
  -d '{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"memory_search","arguments":{"query":"咖啡","limit":3}}}'
```

## 已知边界

- 这是应用内本机 HTTP 服务，靠前台服务保活；应用被系统强制停止后需要重新打开拾光。
- 原生小爱 / 小爱开放平台自定义技能使用另一套 HTTPS Webhook，不在本次 MCP 实现范围内。
- MiAIPlus 是第三方 LSPosed 模块，不是小米官方能力；版本、作用域、重启小爱等步骤以 MiAIPlus 文档为准。
- 协议层验证（本机，2026-11-07）：Android 服务使用官方 MCP Kotlin SDK 0.14.0 + Ktor 3.4.3；`McpServerTest` 覆盖 initialize、202 空通知、双协议版本、tools/list、tools/call、401；`McpOfficialSdkProbeTest` 用官方 `@modelcontextprotocol/sdk` 1.32.2 实测全链路通过；`McpSelfTest` 用 loopback socket 验证同一流程。
- SDK 0.14 的 202 通知默认带 `null` body，已在 Ktor 响应变换阶段清空，以兼容 MiAIPlus 的严格空 body 校验。
- 前台服务类型从 `dataSync` 改为 `specialUse`（本地 MCP 服务更匹配），并在 Activity `onResume` 启动，避免 Android 12+ 后台启动限制。
- **真机 MiAIPlus → 拾光 → 小爱整条链路仍未验证**；若「获取工具」失败，先看设置页自检结果，再按上面「连不上怎么排查」逐项核对。

参考：

- [MiAIPlus 文档](https://github.com/astoHu1/MiAIPlus)
- [小爱开放平台](https://developers.xiaoai.mi.com/)
