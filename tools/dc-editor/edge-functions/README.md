# EdgeOne Pages Functions（仅用于 CurseForge 降级代理）

本目录提供两个粗粒度、强缓存的 EdgeOne Pages Function，仅在主搜索后端不可用且本地模式需要查询 CurseForge 时使用，用于在不暴露 `CURSEFORGE_API_KEY` 的前提下尽可能压缩函数调用次数：

- `GET /api/cf/search`：单次调用内并发合并关键词搜索与精确 `slug` 查找，并裁剪冗余字段返回（含 `latestFiles` SHA-1）。
- `GET /api/cf/bundle`：单次调用内并发获取模组详情（`latestFilesIndexes`）与筛选后的文件列表。
- **Modrinth 请求永远不经过本目录**，前端会直接访问 `api.modrinth.com` / `mod.mcimirror.top`。

## 部署与配置

1. 若你将 `tools/dc-editor` 作为 EdgeOne Pages 站点根目录（或把本 `edge-functions/` 目录复制到已有的 EdgeOne Pages 站点根目录中）：
   - 构建命令：`npm run build`
   - 输出目录：`dist`
2. 在 EdgeOne Pages 控制台 **环境变量** 中添加：
   - `CURSEFORGE_API_KEY`：你的 CurseForge API Key（设为私密环境变量）
   - `PROXY_API_KEY`：可选，代理入口鉴权 Key（支持英文逗号分隔多个密钥；配置后调用方需携带 `X-API-Key` 或 `Authorization: Bearer <key>`，且响应缓存头自动从边缘 `public` 切换为 `private` 以防未鉴权命中缓存）
   - `ALLOWED_ORIGINS`：逗号分隔允许访问的来源，如 `https://cozooo.github.io,https://your-site.com,tauri://localhost`（未配置时默认 `*`）
3. 未开启 `PROXY_API_KEY` 时两个接口输出 `Cache-Control: public, max-age=600, s-maxage=1800, stale-while-revalidate=3600`，充分利用 EdgeOne CDN 边缘缓存降低冷调用次数；开启 `PROXY_API_KEY` 后切换为 `private, max-age=300`。
4. 在 `dc-editor` 前端构建环境变量中填入站点地址（以及可选代理 Key）：
   - `VITE_CF_EDGE_PROXY_BASE=https://your-edgeone-domain.com`（若前端与 Function 同域部署，也可以填 `/` 或同域地址；若配置为主域名时可通过环境变量开启）
   - `VITE_CF_EDGE_PROXY_KEY=your-proxy-api-key`（仅在设置 `PROXY_API_KEY` 时需要）
