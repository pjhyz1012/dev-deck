# 从 DevDeck 发起 Jenkins 构建

可行。v1.4.0 仍只读取 Jenkins 构建和日志。以下是接入建议，尚未在实际 Jenkins 上触发任务。

## 使用流程

在「开发中心 → 项目 → Jenkins」为获准的任务显示「发起构建」。打开后显示完整任务路径、分支和参数，用户核对后确认一次。提交后立即显示排队状态，获得构建号后打开现有构建详情，沿用日志查看和失败诊断。

首期建议只接一个不会发布的测试任务。仅凭任务名或分支无法保证流水线不部署，启用前需核对 Jenkinsfile 和下游任务。生产发布另行审批。

## 服务端接入

1. 检查 DevDeck 服务端到 Jenkins 的网络和反向代理路径。在指定任务上检查账号的读取和构建权限（Job/Read、Job/Build）以及所需的全局和父目录读取权限。建议另设受限构建账号，用户名和 API Token 只留在服务端。
2. 默认关闭触发功能。由管理员单独批准项目与完整任务路径的组合。服务端按当前用户和项目查映射，提交前重新比对。更改项目绑定后须重新授权，不能靠通用 API 调试权限触发。多分支流水线应指定分支子任务，触发根项目可能仅执行扫描。
3. 读取已批准任务的参数定义。首期支持字符串、布尔和枚举值。服务端校验名称、类型、长度和选项。遇到凭据、文件、动态插件等不支持的参数时引导用户到 Jenkins 处理。
4. 复用现有任务路径编码，增加支持空响应、状态码和 Location 响应头的客户端方法。无参数任务向任务路径下的 `build` 发送 POST，参数化任务向 `buildWithParameters` 发送表单 POST。保留 DevDeck 的登录和 CSRF 校验。
5. 从响应的 Location 提取排队编号，只接受配置的 Jenkins 来源和队列路径。通过已配置的 Jenkins 地址查询 `queue/item/<id>/api/json`。等待 `executable.number`，区分排队、取消和启动。记录队列编号，必要时用构建记录中的 queueId 核对。并发时不能用最新一次构建推断归属。
6. 每次确认分配请求 ID，服务端去重并记录发起人、时间、项目、任务、排队号、构建号和结果。日志中不保留令牌或敏感参数。提交超时或无法定位队列项时提示核对 Jenkins，避免自动重发。

## 验收建议

先用模拟服务验证无参数、参数校验、未授权、重复提交、提交超时、队列取消和并发构建归属，再用获准的测试任务验证从排队到查看日志的完整流程。

## Jenkins 官方资料

- [Remote Access API](https://www.jenkins.io/doc/book/using/remote-access-api/)
- [Permissions](https://www.jenkins.io/doc/book/security/access-control/permissions/)
- [Queue.Item](https://javadoc.jenkins.io/hudson/model/Queue.Item.html)
