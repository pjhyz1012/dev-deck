# DevDeck 网页 SSH 终端

服务端版 v1.5.0 起提供。浏览器经 HTTPS 和同源 WebSocket 连接 DevDeck，再由工作台服务器发起 SSH 连接。内网主机看到的是工作台的出口 IP。只允许连接已获授权的服务器，请将工作台的出站访问限制到所需网段和端口。

## 部署和升级

1. 备份工作台数据库、配置及原 JAR。现有外部 MySQL 部署保留原账号与端口，按部署包说明升级。首次启动 Flyway V8 自动创建 `ssh_host`，迁移账号需要 CREATE 权限。
2. 局域网从其他电脑访问时请使用 HTTPS。直接访问 `http://服务器IP:18080` 可以管理主机，但不会出现凭据输入框。仅本机开发访问 localhost 或 127.0.0.1 可使用 HTTP。
3. 已有 HTTPS 入口时，确保反向代理支持 WebSocket 并保留浏览器访问的域名和端口，验证 `/api/ssh/terminal` 能返回 101。工作台自身直接提供 HTTPS 时无需配置转发头。
4. 代理与工作台位于同一台机器时，可保留原端口并把后端绑定在回环地址。以下示例假设 Nginx 运行在宿主机，外部地址为 `https://deck.intra`。容器代理应改用隔离容器网络，不要把后端直通端口暴露给其他客户端。

只有确认工作台只能由可信代理访问且代理会覆盖外部转发头，才将以下项合入原 `.env`。修改后重建应用容器并重新登录。请先配置可信任的站点证书。

```dotenv
DEVDECK_BIND=127.0.0.1
DEVDECK_PORT=18080
COOKIE_SECURE=true
SERVER_FORWARD_HEADERS_STRATEGY=framework
```

在已有的 Nginx HTTPS 虚拟主机中使用下列配置。替换示例域名，非标准 HTTPS 端口需同时写入 Host 和 X-Forwarded-Port。请拒绝未配置的站点域名，避免其他站点共享此入口。

```nginx
location / {
    proxy_pass http://127.0.0.1:18080;
    proxy_http_version 1.1;
    proxy_set_header Host deck.intra;
    proxy_set_header Forwarded "";
    proxy_set_header X-Forwarded-Host deck.intra;
    proxy_set_header X-Forwarded-Port 443;
    proxy_set_header X-Forwarded-Proto https;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header X-Forwarded-Prefix "";
    proxy_set_header X-Forwarded-Ssl "";
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_read_timeout 120s;
}
```

## 连接

1. 进入「SSH 终端 → 添加主机」，填写名称、分组、内网域名或 IP、SSH 端口及用户名。仅接受私有 IPv4 与 IPv6 ULA，拒绝工作台本机接口、回环与链路本地地址。
2. 选择「读取主机指纹」，此时只进行 SSH 密钥交换。请通过管理员或可信服务器控制台独立核对 SHA256 指纹。例如使用 Ed25519 主机密钥时，在服务器控制台执行 `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub -E sha256`。也可以直接填写可信渠道提供的指纹。指纹必须对应服务器协商选中的主机密钥，不能使用个人登录公钥的指纹。
3. 保存后选择「连接主机」。输入密码，或选择私钥文件、粘贴私钥并按需填写口令。建议为工作台使用独立受限账号和专用密钥。不要将私钥发给他人。
4. 放大终端可使用更多空间。离开终端页会提示断开，断开后没有会话恢复功能。最多同时打开四个连接，每个页面一个。15 分钟无输入会断开，即使远端仍在输出。仅支持交互终端，暂不支持跳板机、交互式二次认证与文件传输。

## 数据与排查

- 凭据和终端内容经过工作台服务端内存。工作台数据库只保存主机配置和指纹，个人工作区 JSON 不含主机或密钥。远端主机仍可能保留 shell 历史和审计记录。请勿在代理开启 WebSocket 载荷记录。
- 无法读取指纹时检查工作台所在容器的 DNS、出口 IP、网络授权、端口及服务器支持的主机密钥算法。无需在工作台容器额外开放 SSH 入站端口。
- 指纹变化会阻止登录，先联系管理员核实服务器身份或密钥轮换情况，确认后再编辑主机。
- 登录前断开时先排查站点证书、同源地址、转发头、WebSocket 升级与工作台登录状态。认证失败请核对账号、密钥格式、口令及 SSH 服务端允许的认证方式。

参考 [Nginx WebSocket 代理](https://nginx.org/en/docs/http/websocket.html) 和 [Spring Boot 转发头配置](https://docs.spring.io/spring-boot/3.5/how-to/webserver.html)。
