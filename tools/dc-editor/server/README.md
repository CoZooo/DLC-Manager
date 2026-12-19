# DC Editor Search Backend (`tools/dc-editor/server`)

独立的 Node.js + TypeScript 搜索与跨平台配对服务，用于安全保管 `CURSEFORGE_API_KEY`、按需挂载外部中文/别名模组词库，并一次性向 `dc-editor` 返回聚合搜索与 CurseForge / Modrinth 双平台文件配对结果。

当本服务不可用时，`dc-editor` 前端会自动进入冷却并透明降级到本地模式（Modrinth 直连官方 + CurseForge 走 EdgeOne Pages Functions / MCIM）。

---

## 功能与接口

| 接口 | 方法 | 说明 |
| --- | --- | --- |
| `/healthz` | `GET` | 健康检查，返回数据源模式与当前词库数量 |
| `/v1/search` | `GET` | 聚合检索（支持 `q`、`kind`、`limit`，支持中文、全拼、首字母、URL、`cf:<id>`、`mr:<id>`） |
| `/v1/resolve` | `POST` | 对已选项目或已有 `{ cfId, mrId }` 进行双平台项目关联（SHA-1 / 仓库 URL / Slug） |
| `/v1/versions` | `GET` | 拉取并用 SHA-1 / 文件名 / 语义版本号精确配对双平台文件版本 |

---

## 环境变量（参考 `.env.example`）

| 变量名 | 默认值 | 说明 |
| --- | --- | --- |
| `PORT` / `HOST` | `8787` / `0.0.0.0` | 监听地址与端口 |
| `BASE_PATH` | 空 | 可选路径前缀（例如 `/mod-search`），用于反向代理或外置 API 面板未剥离挂载前缀时的场景；未带前缀的 `/healthz` 仍可访问以便容器健康检查，并会自动归一化多余斜杠与尾部斜杠 |
| `CURSEFORGE_API_KEY` | 空 | CurseForge 官方 API Key（**必填以启用官方 API，仅保存在服务端**） |
| `API_KEY` / `API_KEYS` | 空 | 访问本服务的 API Key 鉴权（`API_KEYS` 支持英文逗号分隔多个密钥用于轮换）。留空表示开放访问；配置后所有 `/v1/*` 需携带 `X-API-Key` 或 `Authorization: Bearer <key>`（`/healthz` 保持免鉴权供健康检查），响应缓存头自动切换为 `private` |
| `ALLOWED_ORIGINS` | `*` | 逗号分隔的允许跨域来源，例如 `https://cozooo.github.io,tauri://localhost` |
| `CORS_ALLOW_HEADERS` | 空 | 可选，额外允许的 CORS 请求头（英文逗号分隔，会与默认的 `Content-Type, X-API-Key, Authorization` 合并），适用于外置 API 管理面板透传自定义鉴权头（如 `apikey,X-Auth-Token`）时的预检请求 |
| `RATE_LIMIT_RPM` | `120` | 单 IP 每分钟请求限制（`0` 表示关闭） |
| `TRUST_PROXY` | `false` | 处于 Nginx / Caddy / Cloudflare 反向代理后时设为 `true` |
| `MOD_INDEX_PATH` | 空 | 可选外部中文模组词库（自动识别 JSON 或 7 列 / 表头 CSV）的本地文件路径（不进 Git 仓库） |
| `MOD_INDEX_URL` | 空 | 可选外部中文模组词库（JSON 或 CSV）的远程 URL |
| `MOD_INDEX_RELOAD_MS` | `0` | 外部词库定时重载间隔（毫秒，最小 `10000`） |
| `ALLOW_MCIM_FALLBACK` | `true` | 官方 CurseForge 瞬时 5xx 时是否回退到 MCIM |
| `ENABLE_MCIM_TRANSLATE` | `false` | 是否附带 MCIM 中文简介（因上游接口不稳定，当前默认关闭） |
| `PREFER_MODRINTH_MIRROR` | `false` | 大陆服务器可设为 `true` 优先请求 MCIM Modrinth 镜像 |

### 外部词库格式（JSON / CSV 自动识别）

`MOD_INDEX_PATH` 或 `MOD_INDEX_URL` 指向的文件支持以下任意格式（均自动去除 UTF-8 BOM 并合并到内置词典）：

1. **JSON 数组或 `{ "entries": [...] }` 结构**（支持 `zh`、`aliases`、`en`、`slug`、`cfSlug`、`mrSlug`、`cfId`、`mrId`、`kind`）：

```json
[
  {
    "zh": "机械动力",
    "aliases": ["大齿轮", "Create"],
    "en": "Create",
    "slug": "create",
    "cfId": 328085,
    "mrId": "LNytGWDc",
    "kind": "mod"
  }
]
```

2. **CSV 表格**（自动跳过 `#` 注释行与空行）：
   - **7 列位置格式**：`id,cfSlug,mrSlug,primaryName,secondaryName,abbr,modIds`（支持双平台不同 slug 的直接配对，如 `irisshaders` ↔ `iris`，并兼容含引号及未转义内引号的字段）。
   - **带表头 CSV**：包含 `zh`、`en`、`slug`、`cfSlug`、`mrSlug`、`aliases`、`cfId`、`mrId`、`kind` 中任意两列以上时自动按列名解析。

只有 `zh` 或 `en` 为必填，其余字段均为可选；服务端启动与重载时会自动清洗并合并内置高频词典，生成全拼和首字母索引。

---

## 本地启动与构建

```sh
cd tools/dc-editor/server
npm install
cp .env.example .env
# 在 .env 或环境里填入 CURSEFORGE_API_KEY
npm run build
npm test
CURSEFORGE_API_KEY="your-key" npm start
```

---

## Docker 部署（推荐）

注意构建上下文需设为 `tools/dc-editor`，因为 Dockerfile 会复用 `src/services/modLookup/core/`：

```sh
cd tools/dc-editor
docker build -f server/Dockerfile -t dc-editor-search-server .
docker run -d \
  --name dc-editor-search \
  --restart unless-stopped \
  -p 8787:8787 \
  -e CURSEFORGE_API_KEY="your-key" \
  -e ALLOWED_ORIGINS="https://your-domain.com,https://cozooo.github.io" \
  -e TRUST_PROXY=true \
  -v /path/to/external-dict:/data:ro \
  -e MOD_INDEX_PATH=/data/custom-mods.json \
  dc-editor-search-server
```

前端构建时配置环境变量即可自动接入：

```sh
VITE_MOD_SEARCH_API_BASE=https://api.your-domain.com
VITE_MOD_SEARCH_API_KEY=your-search-api-key
# 可选：适配外置 API 管理面板的鉴权方式
# x-api-key（默认）| bearer | custom-header | query
VITE_MOD_SEARCH_AUTH_MODE=x-api-key
# 当 VITE_MOD_SEARCH_AUTH_MODE=custom-header 时指定请求头名（如 apikey、X-Auth-Token）
VITE_MOD_SEARCH_AUTH_HEADER=
# 当 VITE_MOD_SEARCH_AUTH_MODE=query 时指定 URL 参数名（默认 api_key）
VITE_MOD_SEARCH_AUTH_QUERY_PARAM=
VITE_CF_EDGE_PROXY_BASE=https://your-edgeone-site.com
VITE_CF_EDGE_PROXY_KEY=your-edge-proxy-key
```
