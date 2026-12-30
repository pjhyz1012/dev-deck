# DevDeck 服务端版 · 使用已有 MySQL

适用于公司内网的个人工作台。应用主机只运行一个 Java 21 容器，网页和 API 共用端口，工作台数据保存在已有 MySQL 实例的独立库中。无需启动第二套 MySQL、Redis 或单独的前端容器。每个实例配置一个登录账号。

## 1. 准备部署目录

从 [GitHub Actions](https://github.com/pjhyz1012/dev-deck/actions/workflows/check.yml) 打开通过的构建，下载 `devdeck-external-mysql`，在装有 Docker 和 Compose v2 的 Linux 服务器解压。

```sh
mkdir -p /opt/devdeck
unzip -n devdeck-external-mysql.zip -d /opt/devdeck
cd /opt/devdeck
chmod 644 devdeck.jar
cp -n env.example .env
chmod 600 .env
```

部署包包含 `devdeck.jar`、`compose.yaml`、`env.example`、`bootstrap.sql` 和本说明。直接使用源码目录时，另从同一次构建的 `devdeck-server` 产物取出 `devdeck.jar` 放到此目录。容器内以 UID 10001 读取 JAR，不需要服务器安装 JDK、Maven 或 Node.js。

**内网无法拉取镜像时**，在同架构的联网机器执行以下命令。将归档与部署包一起通过公司允许的渠道传到内网，在目标机器执行 `docker load -i devdeck-jre.tar`。仅需 Java 运行时镜像。

```sh
docker pull eclipse-temurin:21-jre-alpine
docker save -o devdeck-jre.tar eclipse-temurin:21-jre-alpine
```

## 2. 由 DBA 准备专用库

按 MySQL 8.4 验证。首次部署时，先确认库名 `devdeck` 没有被占用。请 DBA 将 [bootstrap.sql](bootstrap.sql) 中的两处 `192.0.2.10` 换成数据库实际看到的应用来源 IP，审核后在现有实例执行一次，保存返回的随机密码。采用 NAT 时请核实转换后的地址。网络规则只需允许应用访问目标数据库端口。脚本使用 MySQL 8.0.18 起支持的随机密码语法，并要求加密连接。

- 专用账号只在 `devdeck.*` 上拥有读写和当前版本迁移所需的建表、改表、索引、外键权限。应用侧不要填写 root 密码。
- 已有专用空库及账号时，核对授权后跳过建库建用户。启动时 Flyway 自动执行迁移，切勿指向其他业务系统的库。保留 `flyway_schema_history`。
- 从原 Compose 内置库迁移时，先备份并停止旧应用写入，导出整个 DevDeck 库（包含迁移历史），恢复到外部专用空库后再启动新应用。保留原 `DECK_USER`，不要并行启动两个实例写同一库。工作台 JSON 不包含所有项目及服务端数据。

## 3. 编辑 .env

使用专用的 `.env`，避免沿用包含其他系统密钥的文件。下面以数据库域名 `mysql.intra.example` 为例。替换域名、端口、库名和两个密码。工作台密码可用 `openssl rand -hex 24` 生成，须至少 12 个字符、最多 72 个 UTF-8 字节。单引号可避免密码中的美元符号被 Compose 展开，密码里的单引号需用反斜杠转义。

```dotenv
DB_URL='jdbc:mysql://mysql.intra.example:3306/devdeck?connectionTimeZone=UTC&characterEncoding=UTF-8&sslMode=VERIFY_IDENTITY'
DB_USER=devdeck_app
DB_PASSWORD='替换为数据库账号密码'
DECK_USER=admin
DECK_PASSWORD='替换为独立的工作台登录密码'
DEVDECK_BIND=127.0.0.1
DEVDECK_PORT=8080
COOKIE_SECURE=false
```

- `DB_URL` 必须是容器能访问的地址。数据库在同一宿主机时，请使用可达的内网域名，容器中的 `127.0.0.1` 指向容器自身。若 MySQL 仅监听宿主机回环地址，请先与 DBA 确认受限的接入方式。
- 默认要求 Java 信任数据库证书并校验主机名。使用企业 CA 时，请使用已导入 CA 的内部 Java 21 镜像，或按下方配置 JDBC 专用信任库。不要为了消除证书错误关闭校验。
- v2.3 新增「AI 研发中心 → 智能排查」，也可从「日志中心」带入 Trace ID。复用已有 SkyWalking、Loki、GitLab 和工作台记录。从 v2.2 升级不新增数据库迁移，沿用现有端口、MySQL 和密钥配置。参见[使用说明](https://github.com/pjhyz1012/dev-deck/blob/main/README.md#智能故障排查服务端版-v23)。
- v2.2 新增「AI 研发中心 → 诊断中心」。升级前备份专用库、旧 JAR 和配置，保留现有 .env、端口及 MySQL 服务。首次启动 Flyway V14 需要 CREATE、INDEX、REFERENCES 权限，随后分批补录历史摘要。报告较多时请等服务健康检查通过。参见[使用说明](https://github.com/pjhyz1012/dev-deck/blob/main/README.md#统一诊断中心服务端版-v22)。
- v2.1 在链路诊断中加入应用日志、接口性能基线和发布追溯。由 v2.0 升级无需新增数据库表或修改配置。在线查询默认读取应用日志和前一天同期指标，可在查询前调整。参见[使用说明](https://github.com/pjhyz1012/dev-deck/blob/main/README.md#链路关联分析v21)和[导入样例](https://github.com/pjhyz1012/dev-deck/blob/main/docs/skywalking-context.json)。
- v2.0 可在「AI 研发中心 → 链路诊断」在线配置 SkyWalking 连接或导入单条链路，无需额外部署 DevAgent。升级前备份数据库，首次启动 Flyway V13 需 CREATE、INDEX、REFERENCES 权限。保留现有端口、MySQL 和密钥配置。参见 [使用说明](https://github.com/pjhyz1012/dev-deck/blob/main/README.md#skywalking-链路诊断服务端版-v20) 和 [示例文件](https://github.com/pjhyz1012/dev-deck/blob/main/docs/skywalking-trace.json)。
- v1.9 起可在「AI 研发中心 → 构建诊断 → 自动诊断」按项目开启 Jenkins 失败诊断。默认关闭，沿用消息中心的检查周期。升级前备份数据库，首次启动 Flyway V12 需 CREATE、ALTER、INDEX 和 REFERENCES 权限。原端口和数据库配置不变。[自动诊断说明](https://github.com/pjhyz1012/dev-deck/blob/main/README.md#自动诊断相似故障和知识库v19)
- v1.8 起「AI 研发中心 → 代码审查」复用已有 GitLab 配置，也支持无需 GitLab 连接的手动差异导入。请先备份数据库，首次启动 Flyway V11 需要 CREATE、INDEX 权限。原端口及 MySQL 参数可以沿用。[代码审查说明](https://github.com/pjhyz1012/dev-deck/blob/main/README.md#代码审查与影响范围服务端版-v18)
- v1.7 起「AI 研发中心」提供 Jenkins 本地诊断和报告历史，无需部署 DevAgent、GitLab 或模型。模型复核可在「模型设置」中在线配置，密钥沿用 `OPS_MASTER_KEY` 或登录密码加密。升级前请备份专用库，首次启动 Flyway V10 需要 CREATE 和 INDEX 权限。原端口与 MySQL 配置可以沿用。参见 [诊断与复核说明](https://github.com/pjhyz1012/dev-deck/blob/main/README.md#ai-研发中心服务端版-v17)。
- v1.6 起可在「Jenkins 构建」在线配置连接，逐项授权并发起构建。升级前备份数据库，首次启动 Flyway V9 需要 CREATE、INDEX 权限。原端口与 MySQL 参数无需修改。参见 [Jenkins 构建使用说明](https://github.com/pjhyz1012/dev-deck/blob/main/docs/jenkins-builds.md)。
- v1.5 起可在「SSH 终端」在线添加内网主机。先备份数据库，首次启动 Flyway V8 需 CREATE 权限创建 `ssh_host`。从另一台电脑登录终端时，需 HTTPS 入口并开启 WebSocket。参见 [SSH 终端配置示例](https://github.com/pjhyz1012/dev-deck/blob/main/docs/ssh.md)。
- v1.4 起可在「环境管理 → 添加服务」或编辑已有环境时填写内网地址、测试健康接口并单独设置 API 调试权限，保存后立即生效。保留原有 `SERVICE_BASES`、`API_BASES`、`API_WRITE_BASES` 即可，新部署可留空。升级前备份工作台库，首次启动时 Flyway V7 需要 ALTER 权限为 `service_environment` 添加两个字段。
- v1.3 起可直接在「数据与运维 → 数据源管理」添加、测试、编辑或删除业务库的只读连接，`OPS_SOURCES` 可留空。工作台自身仍通过 `DB_URL` 等参数启动。升级时 Flyway V6 会自动创建 `ops_source` 表。
- 连接密码加密保存在工作台数据库中，不随 JSON 导出。默认从工作台登录密码派生密钥。首次保存前可选填独立的 `OPS_MASTER_KEY`（至少 32 个随机字符）并妥善备份。更换所用密钥后，需要在页面重新填写连接密码。GitLab、Jenkins 等集成可稍后按[主项目说明](https://github.com/pjhyz1012/dev-deck#readme)补充。

### 可选 · 配置企业 CA

请 DBA 提供已核实的 CA 信任库 `mysql-trust.p12`，其中只包含受信任证书，不能包含私钥。放在部署目录，确保容器 UID 10001 可读。在同目录新建 `compose.override.yaml`，Compose 默认会合并这个文件。

```yaml
services:
  server:
    volumes:
      - ./mysql-trust.p12:/app/mysql-trust.p12:ro
```

在 `DB_URL` 的结束单引号前追加 `&trustCertificateKeyStoreUrl=file:/app/mysql-trust.p12&trustCertificateKeyStoreType=PKCS12&trustCertificateKeyStorePassword=REPLACE_ME`，将占位符换成经过 URL 编码的信任库密码。不要在 JDBC 地址中放数据库账号密码，也不要转发包含完整连接串的日志。

## 4. 启动和验收

```sh
cd /opt/devdeck
docker compose config --quiet
docker compose config --services
docker compose up -d --wait --wait-timeout 150
docker compose ps
curl -fsS http://127.0.0.1:8080/api/health
```

服务列表应只有 `server`。若修改了监听地址或端口，请同步调整 curl 地址。健康接口返回 `{"status":"UP"}` 表示应用可响应。还需登录「个人设置 → 系统与集成」确认数据库读取正常，保存一条随手记并刷新，核对内容仍在。

默认只有宿主机能访问。推荐同机反向代理使用内网 HTTPS 域名，在站点根路径转发到 `http://127.0.0.1:8080`，保留请求 Host、Cookie 和 `/api/` 路径。启用 HTTPS 后将 `COOKIE_SECURE=true`，重新执行启动命令。代理在其他机器时，绑定应用主机指定的内网 IP 并仅放行代理来源。避免将个人工作台暴露到公网。

## 5. 运维

| 现象 | 处理 |
| --- | --- |
| 容器未就绪 | 执行 `docker compose logs --tail 120 server`，核对 JAR 文件名、读取权限、登录密码长度、端口冲突 |
| Communications link failure | 核实容器 DNS、路由、数据库监听地址、端口和来源放行 |
| Access denied | 核对专用账号、密码、MySQL 实际看到的来源 IP 和库授权 |
| PKIX 或主机名校验失败 | 检查企业 CA、证书链和证书上的域名 |
| Flyway 报错 | 检查目标库、迁移历史与 DDL 权限，禁止清空已有库或手动修改历史表 |
| HTTPS 登录后反复跳转 | 检查反向代理、Cookie 和浏览器实际访问协议 |

更新前先备份专用数据库、旧 JAR 和配置。执行 `docker compose down` 停止应用，将同版本的新 JAR、Compose 文件及必要的配置项放入部署目录，保留原 `.env`，再按第 4 步启动。单纯修改环境变量也需重新执行 `up -d --wait`。停止或移除本项目容器不会移除外部 MySQL。回滚前确认旧版本与库结构兼容，必要时由 DBA 从备份恢复到独立库验证后切换。
