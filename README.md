# DevDeck

面向内网的个人 IT 工作台。v0.6.1 提供两种独立的部署方式，运行时不依赖外部 CDN。

| 部署方式 | 功能与存储 | 启动文件 |
| --- | --- | --- |
| 服务端版 | 个人登录、MySQL、开发中心、环境管理、API 调试、日志中心、GitLab、Jenkins、DevAgent、可选 AI 助手和全部基础工具 | `compose.server.yaml` |
| 本地版 | 无登录，支持本地日志分析，工作台保存在浏览器，不显示开发中心 | `compose.yaml` |

## 工作台使用

- 服务端首页和开发中心共用项目选择。点击构建编号查看日志，切换「最近提交」或「待合并 MR」查看 GitLab 动态。MR 达到接口返回上限时显示 15+。
- 构建成功率按最近 20 条记录中成功的次数除以成功、失败和不稳定的总次数计算。异常构建包含失败和不稳定两类。缺少配置、读取失败和暂无记录分别提示。
- 打开右侧「工作助手」可处理待办。服务端版还可查看异常构建、确认发起 DevAgent 诊断或打开已有报告。在「AI 助手」中可以提问、分析构建、总结提交或生成日报。
- 应用导航可切换卡片和列表。开发工具使用 CodeMirror，支持 JSON、SQL、XML 语法高亮和折叠。按 Ctrl / ⌘ + Enter 执行，拖动分隔条调整宽度，双击还原。小屏幕上下排列输入和输出。

## 服务端版快速启动

需要 Docker Compose v2。在项目根目录操作。已有 `.env` 时请保留原文件，按模板补充配置。

```sh
cp -n .env.example .env
chmod 600 .env
```

在 `.env` 分别填写 `DECK_PASSWORD`、`DB_PASSWORD` 和 `DB_ROOT_PASSWORD`，三者使用不同的随机密码。工作台密码至少 12 个字符，最多 72 个 UTF-8 字节。默认账号为 `admin`，可通过 `DECK_USER` 调整。账号名支持英文字母、数字、点、短横线和下划线。

```sh
docker compose -f compose.server.yaml up -d --build --wait
docker compose -f compose.server.yaml ps
```

打开 [127.0.0.1:8080](http://127.0.0.1:8080)，登录后选择「开发中心 → 新建项目」。不配置外部服务也可以管理项目和使用其他工作台功能。默认端口与本地版相同，同时运行时请调整 `DEVDECK_PORT`。

- 服务端版使用 Java 21、Spring Boot、Spring Security、Flyway 和 MySQL 8.4，前端随 JAR 同源提供。MySQL 仅在 Compose 网络内监听，持久化使用命名卷。通过 `docker compose -f compose.server.yaml down` 停止服务可保留卷。请独立备份数据库，避免用 `down -v` 删除数据。
- 每个实例服务一个个人账号，使用环境变量配置身份和集成凭证，不开放注册。修改工作台密码后重新执行启动命令，旧会话失效。修改用户名会切换工作空间。MySQL 的初始化密码仅在空卷首次启动时生效。
- 默认仅绑定回环地址。公司内网访问可配置 HTTPS 反向代理并设 `COOKIE_SECURE=true`，按需指定服务器的 `DEVDECK_BIND`。请限制可访问范围。部署到站点根路径，反向代理须转发 `/api/` 并保留 Cookie。
- 使用本地版时，请先通过「个人设置 → 导出备份」保存 JSON，再到服务端版导入。不会自动上传旧数据。工作台备份不含开发中心的项目、环境、检查记录和诊断关联。其他页面已保存更新时，旧页面会暂停写入并提示。先导出未保存的修改，再刷新查看最新内容。
- 服务器端会话闲置 8 小时失效。工具箱输入、构建日志和诊断报告正文不写入 DevDeck 数据库。随手记和备份均为明文，切勿记录密码或令牌。

## 开发中心配置

按需在 `.env` 填写以下变量，修改后重新执行服务端版启动命令。服务地址需从容器内可达，包含部署的子路径，末尾不加 `/api`。页面中的「已配置」表示凭证齐全，实际访问结果以相应列表为准。

| 服务 | 服务端变量 | 项目中填写 | 支持操作 |
| --- | --- | --- | --- |
| GitLab | `GITLAB_URL`、`GITLAB_TOKEN` | 数字项目 ID | 默认分支最近 15 条提交、最近 15 条打开的 MR、原页面跳转 |
| Jenkins | `JENKINS_URL`、`JENKINS_USER`、`JENKINS_TOKEN` | 任务名或文件夹路径，如 `team/service` | 最近 20 条构建、状态、耗时、增量控制台日志 |
| DevAgent | `DEVAGENT_URL`、`DEVAGENT_KEY` | 与同一 Jenkins 任务对应的 `projectKey` 和 `jobKey` | 手动发起构建诊断、跟踪任务并展示报告 |

GitLab 和 Jenkins 使用仅具有所需项目读取权限的令牌。开发中心不会触发构建或发布。构建列表有运行中记录时每 8 秒刷新一次，日志按 Jenkins 返回的偏移量每 2 秒增量读取，保留末尾 25 万字符。单次远端响应上限为 8 MiB，超限请在源系统查看。日志可能含敏感数据，请谨慎分享。

DevAgent 适配 v0.28.0 的 `X-DevAgent-Key` 鉴权和 `/api/diagnoses` 接口。失败或不稳定的构建可在确认后发起诊断，工作台仅提交项目键、任务键和构建号。DevAgent 按自身配置访问日志和模型。已有任务的同一构建复用已关联的任务号，每 3 秒更新至结束。更换 Jenkins 路径或诊断映射会清除项目下旧的诊断关联，远端报告保留。

## 环境管理（服务端版）

在「开发中心」创建项目，进入「环境管理 → 添加服务」。同一项目下同名服务按 DEV、TEST、UAT、PROD 四列展示。点击空白格可补充环境，点击已有记录可查看检查时间、响应耗时、版本、Git 提交号，或跳转至服务、Swagger、配置中心和日志平台。删除环境只移除工作台内的记录。删除项目会一并移除关联环境。

手动登记不依赖任何外部接口。要主动检查指定服务，在已有 `.env` 中加入允许检查的服务基础地址，再重建服务端容器。以下地址为示例，需替换成服务容器可达的实际地址。

```dotenv
SERVICE_BASES=https://test.example.internal/orders,https://prod.example.internal/orders
```

```sh
docker compose -f compose.server.yaml up -d --build --wait
```

地址逐项精确匹配，以英文逗号分隔，可包含服务上下文路径。不要附带健康检查路径、用户名密码、查询参数或片段。留空时关闭主动检查。检查只向已登记且允许的基础地址发送固定路径的 GET 请求，不跟随重定向，不附带工作台凭据。快捷入口只通过浏览器打开。服务端仅保存最近一次状态和版本字段，不保存响应原文。

| 方式 | 请求与版本来源 |
| --- | --- |
| 手动登记 | 可填服务地址、版本号、提交号和快捷入口。不会由服务器请求此地址。 |
| Spring Boot | 读取 `/actuator/health` 的 `status`，另从 `/actuator/info` 读取 `build.version` 与 `git.commit.id`，支持完整或短提交号。 |
| 通用 | 读取 `/health`，例如 `{"status":"UP","version":"1.2.3","commit":"a1b2c3d"}`。也可返回单行 UP、OK、HEALTHY 或 DOWN。 |

点击「检查全部」检查当前项目的所有已授权自动检查项，列表筛选不改变检查范围。也可在详情中点击「立即检查」。勾选「每分钟检查」后，仅在当前项目环境页可见且未编辑配置时轮询。异常、超时、未识别状态与恢复在页面内提示，无后台持续巡检或外部通知。

耗时只统计健康接口。单次连接和读取超时分别为 2 秒、3 秒，响应体上限 64 KiB。非 2xx 显示检查失败，HTTP 200 但未识别健康状态时标为未知。版本和提交号分别优先使用本次检测到的信息，缺失时显示手填值并标注。编辑配置会清空旧检查结果。

「版本对比」默认比较 TEST 与 PROD，可改为其他两列。按服务名对齐，分别比较版本号和 Git 提交号。短号仅匹配前缀、字段缺失和环境未登记会单独标注。「仅看差异」只保留有明确版本或提交差异的行。升级前请备份 MySQL，首次启动服务端时 Flyway 自动创建环境表。

## 日志中心

本地版和服务端版均可使用「本地导入」。粘贴日志或选择 UTF-8 文件，最多 2 MiB、5000 条事件。支持普通文本、常见 Java 堆栈和每行一个对象的 JSON 日志，例如：

```jsonl
{"timestamp":"2026-12-28T10:12:01+08:00","service":"gateway","traceId":"ord-42","level":"INFO","message":"收到订单请求"}
{"timestamp":"2026-12-28T10:12:02+08:00","service":"orders","traceId":"ord-42","level":"ERROR","message":"订单回调失败","stack_trace":"java.lang.IllegalStateException: callback\nCaused by: java.net.SocketTimeoutException: Read timed out\n  at shop.Order.send(Order.java:81)"}
```

- 在结果中按服务、级别和关键词筛选。点击「查看链路」会从本次结果提取相同 TraceId 的事件，按时间排列。时间缺失时保留原顺序。可识别 traceId、trace_id、trace.id、X-B3-TraceId 和常见 W3C traceparent 文本。链路只反映已采集和匹配的日志，不推断调用关系。Java 堆栈展示最后一个 Caused by 及其首个栈帧，实际根因需人工核实。
- 日志正文不自动写入数据库或备份，离开日志中心或切换项目会清空结果。预览会尝试遮盖常见凭据，原文仍可能含敏感信息。服务端版点「交给 AI 分析」将选中事件的解析内容带入助手草稿（最多 6000 字符），草稿会留在助手会话中。请人工核对后再确认发送。
- 「记录排查」仅预填环境和 TraceId。标题、排查过程和方案由用户填写，可编辑、标记已解决、搜索和删除。最多 100 条，明文存入个人工作台及其备份。删除项目后可在「全部项目」中查找和清理历史记录。

### 从日志到验证待办

1. 在「日志中心」打开事件详情，点「记录排查」填写问题与解决方案。服务端版也可先点「交给 AI 分析」，核对发送预览，获得回答后点「写入排查草稿」，填写标题再确认保存。
2. 在「排查记录」里点「转为待办」。每条记录最多关联一个验证待办，默认标题含环境与问题标题，后续可独立修改。可在记录下方勾选，也可在首页或「我的待办」处理。点击待办旁的书本图标可以返回原记录。待办完成与故障解决分别确认。删除任一方都会保留另一方。
3. 服务端版可在当前项目的记录上点「AI 复核」。发送前可编辑环境、标题、排查过程和已有方案组成的参考资料，未自动附加原始日志或 TraceId 字段。可编辑回答后追加到方案草稿，合计超过 2000 字会提示先缩短。取消草稿不会改动原记录。排查记录和待办标题会进入明文备份，请核实内容并移除凭据。

### 可选的 Loki 在线查询（服务端版）

未配置时只开放本地导入。先在开发中心创建项目，在「日志中心 → 如何接入在线日志？」中复制项目 ID。服务端 `.env` 示例：

```dotenv
LOKI_URL=https://logs.example.internal
LOKI_TOKEN=
LOKI_SOURCES=11111111-1111-1111-1111-111111111111:TEST=shop,11111111-1111-1111-1111-111111111111:PROD=shop
```

替换示例 ID 和域名后执行 `docker compose -f compose.server.yaml up -d --build --wait`。LOKI_URL 为基础地址，不含查询串或认证信息。可填写只读 Bearer 令牌。多租户或其他认证方式请使用内网只读网关固定租户及权限。不要将含有凭据的配置提交到仓库。

每项映射格式为「项目 UUID:环境=project 标签值」，环境支持 DEV、TEST、UAT、PROD。上例允许该项目查询 `{project="shop",environment="TEST"}` 和对应 PROD 标签下的所有服务，请按授权边界配置。服务名优先读取 service_name、service、app 标签。环境管理中的外部日志链接不参与授权。

服务端调用 Loki 的 `/loki/api/v1/query_range`。时间范围为最近 15 分钟、1 小时、6 小时或 24 小时。在线关键词按正文区分大小写匹配，最多 128 字符，可能出现在 Loki 或网关的访问日志中，请勿输入密码。只显示最近 500 条，单条最多 65536 字符、上游响应最多 8 MiB。按 TraceId 重新查询会替换原关键词，在当前项目、环境和时间范围内重新搜索。建议采集时将异常堆栈合并为单条事件，并将 TraceId 写入正文。

## API 调试（服务端版）

先在「环境管理」中为同一服务登记各环境的基础地址。手动登记也可以使用。管理员通过服务端环境变量分别控制读取与写入，默认全部关闭。示例中的地址请替换为允许调试的实际服务地址，保留服务上下文路径，末尾不带斜杠。

```dotenv
API_BASES=https://test.example.internal/orders,https://prod.example.internal/orders
API_WRITE_BASES=https://test.example.internal/orders
```

已有部署修改 `.env` 后执行 `docker compose -f compose.server.yaml up -d --build --wait`。独立 JAR 通过进程环境变量配置。上面的例子允许测试与生产环境 GET，只允许测试环境写入。健康检查的 `SERVICE_BASES` 不会授予调试权限。

- 目标必须同时属于当前账号的项目、已登记环境和 `API_BASES`。服务端固定基础地址，只接受下级相对路径，不跟随跳转。调试权限覆盖基础地址下的接口，请限定到可调试的业务路径。请勿加入管理接口、未授权网关或工作台自身。
- 写入还要求该地址在 `API_WRITE_BASES` 中。支持 POST、PUT、PATCH、DELETE。写操作、登记为 PROD 的环境和双环境对比都会先弹出确认框。超时后先核实远端状态，再决定是否重发。
- 进入「API 调试」，选择项目、服务、环境。路径如 `/v1/orders/{{orderId}}`。请求参数和环境变量均为每行一个 `名称=值`，请求头为每行一个 `名称: 值`。例如在变量中添加 `orderId=1001`。路径变量及参数自动编码，请求头和正文按原值替换。默认按 JSON 校验非空请求体，发送表单或普通文本时显式设置 Content-Type。
- 支持常用请求头和部分 X- 自定义头，不透传浏览器 Cookie 或工作台会话。目标接口需要认证时，可在请求头使用 `Authorization: Bearer {{token}}` 并在对应环境填写临时变量。最多 32 个请求头，单值不超过 4096 个可打印 ASCII 字符。单次请求体上限 256 KiB，响应体上限 1 MiB，请求超时 15 秒。
- 同一服务的两个环境可以用 GET 对比状态码和正文。两个环境分别替换变量。JSON 按路径列出差异，忽略对象键顺序，数组按下标对比。数字按原始字面量比较，重复键只比较最后一个值。其他内容按行对比。最多显示 200 处差异。响应以 UTF-8 文本显示，可切换原文和常用响应头。HTTP 错误可转到 AI 助手，先检查内容，再确认发送。
- cURL 导入支持 POSIX 引号、续行、`-X`、`-H`、`-d`、`--data-raw` 等常用参数，要求完整地址能匹配项目服务。只解析文本，不执行命令或读取本地文件。导出会展开变量，分享前请移除密钥和业务数据。
- 收藏为明文模板，进入工作台数据库和 JSON 备份，最多 50 条。保存前请检查敏感字段，常见明文凭据会被提示改用变量，匹配规则不能识别所有敏感信息。变量按服务环境和配置版本隔离。变量、最近 30 条请求历史仅在当前页面的项目会话中保留，刷新、切换项目或退出即清除，不自动保存响应。

## AI 助手（服务端版，可选）

默认关闭。选择公司允许使用的 Chat Completions 兼容服务。在原有 `.env` 中补充以下变量，示例地址和模型名需替换为内网实际值。

```dotenv
AI_BASE_URL=https://ai.example.internal/v1
AI_MODEL=your-model
AI_API_KEY=
```

`AI_BASE_URL` 是从服务容器可达的接口前缀，服务端自动追加 `/chat/completions`。需要认证时填写 `AI_API_KEY`，服务端用 Bearer 方式传递，留空时不发认证头。缺少地址或模型名时不启用。更新已有部署时保留原有数据库和账号配置，在项目目录执行 `docker compose -f compose.server.yaml up -d --build --wait`。使用 JAR 时通过环境变量注入，重启进程即可。

进入「工作助手 → AI 助手」。顶部显示配置的模型和网关来源，不代表已联通。可先发送一个不含业务数据的问题验证连接。模型接口按非流式请求处理，连接超时 4 秒，读取超时 90 秒，每个实例最多同时处理两次推理。请按需调整反向代理等待时间。

| 入口 | 默认准备的资料 |
| --- | --- |
| 自由提问 | 无。可以手动添加资料。追问只带上一次的问题与回答。 |
| 构建分析 | 所选失败或不稳定构建的编号、状态、时间和耗时。点击「读取日志片段」才从 Jenkins 读取，最多四段，保留已读取内容的末尾 6000 字符。未读到末尾时会标注。 |
| 提交总结 | 当前项目默认分支最近至多 15 条提交的短编号、作者和标题，不读取代码差异。 |
| 工作日报 | 按浏览器本地日期筛选今天完成的待办、已加载的最近 15 条提交和 20 次构建中的今日记录。另附最多 10 条未完成待办作为计划参考。历史待办缺少完成时间时不会算作当天完成。项目动态可能包含其他成员的工作，请核对。 |

问题最多 2000 字符，资料最多 12000 字符。先编辑资料，再预览和确认发送。浏览器尝试隐藏常见凭证，无法覆盖所有敏感信息，发送前请人工检查。服务端只将问题、预览的资料和对应的固定任务提示发给配置的模型。不会自动附带随手记、其他项目或工作台备份。模型网关可能按自身策略留存内容。

对话暂存在页面内，刷新、退出或切换项目会清空。可编辑、复制回答，手动追加到随手记，或在日志分析和排查复核后写入草稿并确认保存。AI 助手不执行命令或触发构建。原「工作概览」中的 DevAgent 诊断使用独立的服务和确认流程，两者可单独配置。

## 已有 MySQL 或内网离线部署

可从 GitHub Actions 下载 `devdeck-server` 产物并解压，使用 Java 21 运行其中的 `devdeck.jar`。先在 MySQL 建立专用空库和用户，授权其在该库内执行迁移与读写。通过进程环境注入 `DB_URL`、`DB_USER`、`DB_PASSWORD`、`DECK_USER`、`DECK_PASSWORD` 和所需集成变量。JAR 不会自动读取 Compose 的 `.env` 文件。

```sh
export DB_URL='jdbc:mysql://127.0.0.1:3306/devdeck?connectionTimeZone=UTC&characterEncoding=UTF-8'
export DB_USER=devdeck
java -jar devdeck.jar --server.address=127.0.0.1 --server.port=8080
```

服务健康检查为 `GET /api/health`。如需离线导入 Docker，可在同架构构建机执行 `docker compose -f compose.server.yaml build` 并拉取 `mysql:8.4`，用 `docker save -o devdeck-server.tar devdeck-server:0.6.1 mysql:8.4` 打包。在内网机器执行 `docker load -i devdeck-server.tar`，准备好配置后运行 `docker compose -f compose.server.yaml up -d --no-build --wait`。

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

工具箱提供 JSON、XML、SQL 格式化，时间戳转换，Base64、URL 参数及 Unicode 编解码，UUID v4 生成，文本去重排序、SQL IN 列表生成、JSON 与文本双栏对比、UTF-8 Hex 编解码、基础 HTML 实体转义和 URL 查询参数与 JSON 互转。用 Ctrl / ⌘ + Enter 执行。切换工具时保留临时输入，关闭该标签或刷新网页后清空。XML 输出会省略声明，格式化可能改变空白，签名报文请保留原文。SQL 工具仅处理文本。

## 本地开发

建议使用 Node.js 24 和 npm。以下命令启动本地版。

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
VITE_SERVER_MODE=true npm run build
node tests/dashboard.mjs
```

如有本地 Chromium，可设置 `CHROMIUM_PATH` 指向其可执行文件。端到端测试使用临时浏览器上下文和模拟目标地址。

服务端单元与集成测试使用 JDK 21、Maven 3.9 和 H2，可执行 `mvn -f server/pom.xml test`。完整服务端构建使用 `Dockerfile.server`。GitHub Actions 以 `compose.server.yaml` 配合 `tests/compose.simulated.yaml` 启动隔离的 MySQL 和模拟上游，再运行 `tests/server.mjs`。此测试会修改测试账号的随手记和项目，请勿指向生产环境。

## 本地版部署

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
docker save -o devdeck.tar devdeck:0.6.1
```

将镜像文件与 `compose.yaml` 拷贝到内网服务器，执行：

```sh
docker load -i devdeck.tar
docker compose up -d --no-build
```

## 本地版数据与边界

- 预置应用仅提供导航模板，未绑定实际内网服务。没有登录、跨设备同步、GitLab / Jenkins API、发布操作或 AI 调用。
- 配置和个人内容保存在当前站点的 localStorage。换浏览器、换域名、协议或端口时，请先导出备份，再从新站点导入。只导入可信文件，导入会替换现有记录。
- 本地记录和备份都是明文，请勿存放令牌、密码或其他敏感信息。共用电脑请使用独立浏览器配置。建议单独分配站点域名并启用 HTTPS，按需在反向代理层配置公司认证。
- 应用图标来自 Simple Icons，界面图标来自 Lucide。各产品商标归其权利人所有。
