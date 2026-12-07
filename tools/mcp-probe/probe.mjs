#!/usr/bin/env node
/**
 * 独立 MCP 探针：用官方 @modelcontextprotocol/sdk 对 Streamable HTTP 服务做
 * initialize → tools/list → tools/call 的端到端握手，验证服务可被真实客户端使用。
 *
 * 用法：
 *   node probe.mjs <url> <token> [protocolVersion]
 *   例：node probe.mjs http://127.0.0.1:8711/mcp <拾光设置页的 Token>
 *
 * 首次运行前：npm install（本目录）。
 * 退出码：0 = 全部通过；1 = 握手或调用失败；2 = 参数错误。
 */
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StreamableHTTPClientTransport } from "@modelcontextprotocol/sdk/client/streamableHttp.js";

const [url, token, protocolVersion] = process.argv.slice(2);
if (!url || !token) {
  console.error("usage: node probe.mjs <url> <token> [protocolVersion]");
  process.exit(2);
}

const fail = (step, error) => {
  console.error(`PROBE FAIL at ${step}: ${error?.message ?? error}`);
  process.exit(1);
};

const client = new Client({ name: "shiguang-mcp-probe", version: "1.0.0" });
const transport = new StreamableHTTPClientTransport(new URL(url), {
  requestInit: {
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(protocolVersion ? { "MCP-Protocol-Version": protocolVersion } : {}),
    },
  },
});

try {
  await client.connect(transport);
} catch (error) {
  fail("initialize", error);
}

const serverInfo = client.getServerVersion?.();
console.log(
  `PROBE connected name=${serverInfo?.name ?? "?"} version=${serverInfo?.version ?? "?"}`,
);

let tools;
try {
  ({ tools } = await client.listTools());
} catch (error) {
  fail("tools/list", error);
}
console.log(`PROBE tools: ${tools.map((t) => t.name).join(", ") || "(none)"}`);
if (!tools.length) {
  fail("tools/list", new Error("server returned zero tools"));
}

const target = tools.find((t) => t.name === "memory_search") ?? tools[0];
let callResult;
try {
  callResult = await client.callTool({
    name: target.name,
    arguments: target.name === "memory_search" ? { query: "探针", limit: 1 } : {},
  });
} catch (error) {
  fail(`tools/call ${target.name}`, error);
}
const text = Array.isArray(callResult.content)
  ? callResult.content.map((c) => c.text ?? "").join("")
  : "";
console.log(`PROBE call ok isError=${callResult.isError === true} text=${text.slice(0, 120)}`);

try {
  await client.close();
} catch {
  /* 关闭失败不影响握手结论 */
}
console.log("PROBE PASS");
process.exit(0);
