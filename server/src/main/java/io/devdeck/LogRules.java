package io.devdeck;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

final class LogRules {
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[0-?]*[ -/]*[@-~]|\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)");
    private static final String CHECKOUT_REVISION = "couldn['’]t find any revision to build";
    private static final String MANIFEST_REQUEST = "\\b(?:HEAD|GET)\\b[^\\r\\n]*/manifests/[^\\r\\n]+";
    private static final Pattern REGISTRY_REFUSED = Pattern.compile(
        MANIFEST_REQUEST + "\\bconnect:\\s*connection refused\\b", Pattern.CASE_INSENSITIVE);
    private static final List<Rule> RULES = List.of(
        rule("MAVEN_DEPENDENCY", "Could not (?:resolve|find|transfer) (?:dependencies|artifact)|Failed to (?:collect|read) dependencies|Non-resolvable parent POM|Failed to read artifact descriptor|The following artifacts could not be resolved"),
        rule("JAVA_COMPILATION", "cannot find symbol|package .{1,150} does not exist|incompatible types:|method .{1,150} cannot be applied|illegal start of (?:expression|type)|class, interface, enum, or record expected|invalid target release|release version \\d+ not supported"),
        rule("TYPESCRIPT", "\\berror TS\\d{4,5}\\b|\\bTS\\d{4,5}\\s*:"),
        rule("VUE_VITE", "\\[vite(?::[^\\]]+)?\\].*(?:failed to resolve|error|could not resolve)|Rollup failed to resolve import|\\[plugin:vite:[^\\]]+\\].*(?:failed|error|missing)|\\[@vue/compiler-sfc\\].*(?:error|required|missing)"),
        rule("NPM", "\\bnpm (?:error|ERR!)\\s+(?:code\\s+)?(?:ERESOLVE|EINTEGRITY|ENOTEMPTY|EBADENGINE|ELIFECYCLE|E404|ENOENT)\\b|unable to resolve dependency tree"),
        rule("NODE", "\\bERR_(?:MODULE_NOT_FOUND|REQUIRE_ESM|PACKAGE_PATH_NOT_EXPORTED)\\b|JavaScript heap out of memory|(?:^|\\s)node:\\s*(?:not found|command not found)"),
        rule("TEST_FAILURE", "Tests run:\\s*\\d+,\\s*(?:Failures:\\s*[1-9]\\d*|Failures:\\s*\\d+,\\s*Errors:\\s*[1-9]\\d*)|AssertionFailedError|\\bAssertionError\\b|^\\s*(?:\\[ERROR\\]\\s*)?Failed tests:"),
        rule("SPRING_BOOT", "NoSuchBeanDefinitionException|BeanCreationException|UnsatisfiedDependencyException|ConfigurationPropertiesBindException|Failed to bind properties under|Web server failed to start\\. Port"),
        rule("GIT_CHECKOUT", CHECKOUT_REVISION),
        new Rule("NETWORK", REGISTRY_REFUSED),
        rule("DOCKER", "failed to solve:|manifest unknown|denied: requested access to the resource is denied|Cannot connect to the Docker daemon|pull access denied|no matching manifest for|error during connect:.*docker"),
        rule("JENKINS", "Cannot contact [^:]+:.*(?:offline|channel)|Agent .*(?:went offline|is offline)|hudson\\.remoting\\.ChannelClosedException|No such DSL method|WorkflowScript:\\s*\\d+:.*(?:unexpected|expecting|error)"),
        rule("NETWORK", "Connection (?:refused|timed out)|Read timed out|UnknownHostException|Could not resolve host|Temporary failure in name resolution|PKIX path building failed|SSLHandshakeException|certificate verify failed|\\b(?:HTTP(?:/\\d(?:\\.\\d)?)?\\s+|status code[=: ]+)(?:502|503|504)\\b")
    );

    private static Rule rule(String category, String expression) {
        return new Rule(category, Pattern.compile(expression, Pattern.CASE_INSENSITIVE));
    }

    static String stripAnsi(String text) { return ANSI.matcher(text).replaceAll(""); }

    static Guidance advice(String category,String observation) {
        return guidance(category,observation).orElseGet(()->switch(category) {
            case "MAVEN_DEPENDENCY" -> tip("Maven 依赖解析失败","核对依赖坐标、父 POM、私服镜像及读取权限。","在同一节点验证缺失的构件可以解析，再运行原构建。");
            case "JAVA_COMPILATION" -> tip("Java 编译错误","按报错文件和行号检查符号、依赖版本、JDK 和编译目标。","使用构建节点相同的 JDK 编译受影响模块。");
            case "TYPESCRIPT" -> tip("TypeScript 类型检查异常","按 TS 错误编号核对类型声明、调用参数和依赖版本。","在同一锁文件和 tsconfig 下重跑类型检查。");
            case "VUE_VITE" -> tip("Vue / Vite 构建异常","检查组件语法、导入路径大小写、别名和插件配置。","按 Jenkins 的构建模式重新打包。");
            case "NPM" -> tip("npm 依赖或脚本异常","查看 npm 错误编号，核对锁文件、依赖约束、镜像与脚本。","使用相同 Node 版本验证安装与构建脚本。");
            case "NODE" -> tip("Node.js 运行异常","核对节点的 Node 版本、模块加载方式和可用内存。","在原节点单独验证出错的脚本。");
            case "TEST_FAILURE" -> tip("自动化测试失败","打开测试报告，定位第一个失败用例及实际值与期望值的差异。","先复测该用例，再验证完整测试集。");
            case "SPRING_BOOT" -> tip("Spring 应用启动异常","查看最深层 Caused by，核实 Bean 依赖、激活的环境、配置和端口。","用相同环境启动并核查健康状态。");
            case "NETWORK" -> tip("网络或 TLS 连接异常","在实际构建节点核查域名解析、目标服务状态、代理和证书链。","确认节点能通过正常证书校验访问目标服务。");
            case "DOCKER" -> tip("Docker 镜像构建或拉取失败","核对 Dockerfile 失败步骤、镜像标签、平台及仓库授权。","在同一构建器验证失败步骤。");
            case "JENKINS" -> tip("Jenkins 流水线或节点异常","核对 Jenkinsfile 报错行、插件、节点在线状态及执行器日志。","验证流水线语法和目标节点可用性。");
            default -> new Guidance("未定位到明确错误","查看原始控制台中首个失败阶段及其前后的日志。","补充失败步骤输出，对照上次成功构建的参数与运行环境。","当前规则未匹配到具体错误，不能据此推断根因。");
        });
    }

    private static Guidance tip(String label,String fix,String verification) {
        return new Guidance(label,fix,verification,"根据首条匹配日志归类，需结合失败阶段验证，可能存在其他原因。");
    }

    static Optional<Match> firstMatch(String log) {
        return ANSI.matcher(log).replaceAll("").lines().map(String::strip)
            .filter(line -> !line.startsWith("+ ") && !line.startsWith("at "))
            .flatMap(line -> RULES.stream().filter(rule -> rule.pattern().matcher(line).find())
                .limit(1).map(rule -> new Match(rule.category(), excerpt(line))))
            .findFirst();
    }

    static Optional<Guidance> guidance(String category, String observation) {
        if ("GIT_CHECKOUT".equals(category)) {
            return Optional.of(new Guidance(
                "Git 检出失败，未找到目标版本",
                "核对 Job 的 Git 仓库地址、目标分支或提交、fetch refspec，以及 Jenkins 使用的凭据能否读取该目标。",
                "确认目标 revision 能被该 Job 解析，重跑后检查 Jenkins 是否记录了实际检出的提交 SHA。",
                "仅凭这段日志，无法确定分支、refspec、仓库配置还是读取权限导致 revision 无法解析。"));
        }
        if ("NETWORK".equals(category) && REGISTRY_REFUSED.matcher(observation).find()) {
            return Optional.of(new Guidance(
                "镜像仓库连接被拒绝",
                "从执行镜像构建的 Docker 或 BuildKit 环境核对仓库域名解析、端口监听及代理或防火墙的拒绝记录。",
                "确认构建器到仓库的 HTTPS 连接恢复后，重新执行原镜像构建，检查日志中对应的 manifest 请求。",
                "日志只确认 TCP 连接被拒绝，还需核实仓库端口监听、代理和网络策略。"));
        }
        return Optional.empty();
    }

    record Guidance(String hypothesis, String fix, String verification, String unknown) {}

    private static String excerpt(String line) {
        String clean = line.replaceAll("[\\p{Cc}&&[^\\t]]", "");
        int length = clean.codePointCount(0, clean.length());
        return length <= 480 ? clean : clean.substring(0, clean.offsetByCodePoints(0, 480)) + "…";
    }

    record Match(String category, String excerpt) {}
    private record Rule(String category, Pattern pattern) {}
}
