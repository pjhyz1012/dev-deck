# DevDeck

面向内网的个人 IT 工作台。首版使用 Vue 3、TypeScript 和 Vite，部署产物是静态文件。运行时不依赖 CDN、数据库或外部模型服务。

## 首次使用

1. 在首页点击 GitLab、Jenkins 等预置入口，填写实际地址。也可以点击「添加应用」创建自己的入口。
2. 每个应用至少填写一个地址，可设置默认、DEV、TEST、UAT 和 PROD。单地址直接打开，多地址先选择环境。生产入口会单独标色。
3. 在「应用导航」编辑、分组、收藏或拖动排序。在「开发工具」点击星标调整首页工具，前四项同步到侧栏。
4. 用「自定义布局」调整模块顺序与可见性。「个人设置」提供显示名称、浅色、深色、跟随系统和 JSON 备份恢复。
5. 首页三条入门待办可以勾选、编辑或删除。待办、随手记与最近使用记录都由当前浏览器管理。

## 快捷命令

用 Ctrl + K 或 ⌘ + K 打开，方向键选择，Enter 执行，Esc 关闭。

| 输入 | 结果 |
| --- | --- |
| `json`、`sql`、`xml` | 打开对应工具 |
| `prod gitlab` | 打开已配置的 GitLab 生产地址 |
| `time 1735689600` | 预览本地时间，回车查看 UTC |
| `todo 核对发布单` | 添加待办 |
| `note 下午联调` | 追加随手记 |

工具箱提供 JSON、XML、SQL 格式化，时间戳转换，Base64、URL 参数及 Unicode 编解码，UUID v4 生成，文本去重排序和 SQL IN 列表生成。用 Ctrl / ⌘ + Enter 执行。切换工具时保留临时输入，关闭该标签或刷新网页后清空。XML 输出会省略声明，格式化可能改变空白，签名报文请保留原文。SQL 工具仅处理文本。

## 本地开发

建议使用 Node.js 24 和 npm。

```sh
npm ci
npm run dev
```

执行测试与生产构建：

```sh
npm test
npm run build
npx playwright install chromium
npm run test:e2e
```

如有本地 Chromium，可设置 `CHROMIUM_PATH` 指向其可执行文件。端到端测试使用临时浏览器上下文和模拟目标地址。

## 内网部署

### Docker Compose

```sh
docker compose up -d --build
```

默认仅监听 [127.0.0.1:8080](http://127.0.0.1:8080)。可通过已有的内网反向代理接入。若需直接监听内网网卡，在项目根目录创建本地 `.env`，设置 `DEVDECK_BIND` 为服务器实际内网 IP，`DEVDECK_PORT` 为所需端口，再执行上述命令。请按公司网络规则限制访问。

### 静态文件或离线部署

在有依赖源的构建机执行 `npm ci && npm run build`，将 `dist/` **目录内的所有文件**按原结构复制到内网静态站点，使用 HTTP(S) 访问。SQL 模块按需加载，请保留整个 assets 目录。部署到子目录时请通过带末尾斜杠的地址访问。

若离线服务器使用 Docker，在同架构构建机执行：

```sh
docker compose build
docker save -o devdeck.tar devdeck:0.1.0
```

将镜像文件与 `compose.yaml` 拷贝到内网服务器，执行：

```sh
docker load -i devdeck.tar
docker compose up -d --no-build
```

## 数据与边界

- 预置应用仅提供导航模板，未绑定实际内网服务。没有登录、跨设备同步、GitLab / Jenkins API、发布操作或 AI 调用。
- 配置和个人内容保存在当前站点的 localStorage。换浏览器、换域名、协议或端口时，请先导出备份，再从新站点导入。只导入可信文件，导入会替换现有记录。
- 本地记录和备份都是明文，请勿存放令牌、密码或其他敏感信息。共用电脑请使用独立浏览器配置。建议单独分配站点域名并启用 HTTPS，按需在反向代理层配置公司认证。
- 应用图标来自 Simple Icons，界面图标来自 Lucide。各产品商标归其权利人所有。
