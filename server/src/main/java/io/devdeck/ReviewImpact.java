package io.devdeck;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;


final class ReviewImpact {
    private static final int REFERENCE_LIMIT = 24;
    private static final String IDENTIFIER = "[\\p{javaJavaIdentifierStart}][\\p{javaJavaIdentifierPart}]*";
    private static final Pattern IMPORT = Pattern.compile(
        "^\\s*import\\s+(" + IDENTIFIER + "(?:\\." + IDENTIFIER + ")+)\\s*;\\s*(?://.*)?$");
    private static final Pattern JAVA_SOURCE = Pattern.compile(
        "^(?:.+/)?src/(?:main|test)/java/((" + IDENTIFIER + "/)*" + IDENTIFIER + ")\\.java$");
    private static final Pattern SHARED_MODULE = Pattern.compile("(?:^|[-_.])(?:common|shared)(?:$|[-_.])");
    private static final Set<String> BUILD_FILES = Set.of("pom.xml", "build.gradle", "build.gradle.kts",
        "settings.gradle", "settings.gradle.kts", "gradle.properties", "package.json", "package-lock.json",
        "pnpm-lock.yaml", "yarn.lock", "dockerfile", "jenkinsfile", ".gitlab-ci.yml");
    private static final Set<String> MODULE_FILES = Set.of("pom.xml", "build.gradle", "build.gradle.kts",
        "settings.gradle", "settings.gradle.kts", "package.json", "package-lock.json", "pnpm-lock.yaml", "yarn.lock");
    private static final Set<String> API_DIRS = Set.of("controller", "controllers", "endpoint", "endpoints", "api");
    private static final Set<String> DATA_DIRS = Set.of("dao", "repository", "repositories", "mapper", "mappers");
    private static final Set<String> SHARED_DIRS = Set.of("common", "shared", "util", "utils");

    private ReviewImpact() {}

    enum Area {
        API("回归受影响接口的请求校验、响应兼容性和异常响应。"),
        SERVICE("回归业务主流程、边界条件及失败分支。"),
        DATA("用测试数据库回归相关查询、写入条件与事务行为。"),
        DATABASE("在测试库验证全新安装和从现有版本升级，核对迁移后的数据。"),
        SHARED("用该共享代码的实际调用方做回归，检查接口和行为兼容性。"),
        CONFIG("在相关环境验证启动、配置覆盖及缺省配置。"),
        BUILD("用变更后的依赖和构建配置执行一次干净构建及测试。"),
        FRONTEND("回归受影响的页面或组件，检查接口成功、失败和空状态。"),
        TEST("执行已变更的测试并核对断言预期。"),
        OTHER("");

        final String check;

        Area(String check) {
            this.check = check;
        }
    }

    record Change(String path, String previousPath, String kind) {}
    record ImportLine(String path, int line, String qualifiedName) {}
    record Reference(String fromPath, int line, String toPath, String qualifiedName) {}
    record Group(String module, Area area, List<String> paths) {}
    record Report(List<Group> groups, List<Reference> references, boolean referencesLimited, List<String> checks) {}
    private record GroupKey(String module, Area area) {}

    static void addImport(List<ImportLine> headers, String path, int line, String text) {
        if (line > 0 && line <= 200 && text.length() <= 480 && path.endsWith(".java")) {
            var match = IMPORT.matcher(text);
            if (match.matches() && match.group(1).length() <= 400) {
                headers.add(new ImportLine(path, line, match.group(1)));
            }
        }
    }

    static Report prepare(List<ChangeAnalysis.File> files, List<ImportLine> imports) {
        var changes = new LinkedHashSet<Change>();
        for (var file : files) changes.add(new Change(file.path(), file.from(), file.action()));
        var groups = new LinkedHashMap<GroupKey, List<Change>>();
        for (Change change : changes) {
            GroupKey current = classify(change.path());
            groups.computeIfAbsent(current, ignored -> new ArrayList<>()).add(change);
            if (!change.previousPath().isEmpty()) {
                GroupKey previous = classify(change.previousPath());
                if (!previous.equals(current)) groups.computeIfAbsent(previous, ignored -> new ArrayList<>()).add(change);
            }
        }
        var sortedGroups = groups.entrySet().stream()
            .sorted(Map.Entry.comparingByKey(Comparator.comparing(GroupKey::module).thenComparing(GroupKey::area)))
            .map(entry -> new Group(entry.getKey().module(), entry.getKey().area(), entry.getValue().stream().map(Change::path).toList()))
            .toList();
        var checks = new ArrayList<>(sortedGroups.stream().map(group -> group.area().check).filter(check -> !check.isEmpty()).distinct().toList());
        var references = references(changes, imports);
        if (files.stream().anyMatch(f -> f.action().equals("删除") || f.action().equals("重命名")))
            checks.add("检查旧路径、导入引用及依赖该文件的部署脚本。");
        if (!files.isEmpty() && sortedGroups.stream().noneMatch(g -> g.area() == Area.TEST))
            checks.add("本次可见差异未包含测试文件，确认现有用例覆盖受影响的场景。");
        return new Report(sortedGroups, references.stream().limit(REFERENCE_LIMIT).toList(),
            references.size() > REFERENCE_LIMIT, checks);
    }

    private static List<Reference> references(Set<Change> changes, List<ImportLine> imports) {
        var activePaths = new HashSet<String>();
        var targetByType = new HashMap<String, String>();
        var ambiguous = new HashSet<String>();
        for (Change change : changes) {
            if ("删除".equals(change.kind())) continue;
            activePaths.add(change.path());
            // Conventional Maven and Gradle Java paths provide a fully qualified type candidate.
            var match = JAVA_SOURCE.matcher(change.path());
            if (!match.matches()) continue;
            String type = match.group(1).replace('/', '.');
            String previous = targetByType.putIfAbsent(type, change.path());
            if (previous != null && !previous.equals(change.path())) ambiguous.add(type);
        }
        var links = new LinkedHashSet<Reference>();
        for (ImportLine line : imports) {
            String target = targetByType.get(line.qualifiedName());
            if (target != null && activePaths.contains(line.path()) && !line.path().equals(target)
                    && !ambiguous.contains(line.qualifiedName())) {
                links.add(new Reference(line.path(), line.line(), target, line.qualifiedName()));
            }
        }
        return List.copyOf(links);
    }

    private static GroupKey classify(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        int lastSlash = lower.lastIndexOf('/');
        String name = lower.substring(lastSlash + 1);
        var dirs = List.of(lower.substring(0, lastSlash + 1).split("/"));
        int sourceRoot = dirs.indexOf("src");
        String module = ".";
        if (sourceRoot > 0) module = String.join("/", List.of(path.split("/")).subList(0, sourceRoot));
        else if (sourceRoot < 0 && lastSlash > 0) {
            module = MODULE_FILES.contains(name) ? path.substring(0, lastSlash) : path.substring(0, path.indexOf('/'));
        }
        return new GroupKey(module, area(lower, name, dirs, module, sourceRoot));
    }

    private static Area area(String path, String name, List<String> dirs, String module, int sourceRoot) {
        if ((sourceRoot >= 0 && dirs.size() > sourceRoot + 1 && "test".equals(dirs.get(sourceRoot + 1)))
                || dirs.contains("tests") || dirs.contains("__tests__") || name.matches(".*[.](test|spec)[.][jt]sx?") || name.endsWith("test.java") || name.endsWith(".spec.ts") || name.endsWith(".test.ts"))
            return Area.TEST;
        if (BUILD_FILES.contains(name)) return Area.BUILD;
        String rootedPath = "/" + path;
        if (dirs.contains("migrations") || rootedPath.contains("/db/migration/") || rootedPath.contains("/db/changelog/")) return Area.DATABASE;
        if (name.endsWith(".proto") || name.startsWith("openapi.")) return Area.API;
        if (name.endsWith("mapper.xml") || name.endsWith(".sql")) return Area.DATA;
        if (name.endsWith(".java")) {
            var packages = sourceRoot >= 0 ? dirs.subList(Math.min(sourceRoot + 2, dirs.size()), dirs.size()) : dirs;
            if (name.endsWith("dto.java") || name.endsWith("controller.java") || name.endsWith("endpoint.java")) return Area.API;
            if (name.endsWith("repository.java") || name.endsWith("mapper.java") || name.endsWith("dao.java")) return Area.DATA;
            if (name.endsWith("service.java") || name.endsWith("serviceimpl.java")) return Area.SERVICE;
            if (name.endsWith("config.java") || name.endsWith("configuration.java")) return Area.CONFIG;
            for (String segment : packages.reversed()) {
                if (API_DIRS.contains(segment)) return Area.API;
                if (DATA_DIRS.contains(segment)) return Area.DATA;
                if ("service".equals(segment) || "services".equals(segment)) return Area.SERVICE;
                if ("config".equals(segment)) return Area.CONFIG;
                if (SHARED_DIRS.contains(segment)) return Area.SHARED;
            }
        }
        if (name.matches(".*\\.(vue|[cm]?[tj]sx?|svelte|html)") || name.endsWith(".css") || name.endsWith(".scss")) return Area.FRONTEND;
        if (name.endsWith(".yml") || name.endsWith(".yaml") || name.endsWith(".properties") || name.equals(".env.example"))
            return Area.CONFIG;
        var moduleName = module.substring(module.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if (SHARED_MODULE.matcher(moduleName).find() || intersects(dirs, SHARED_DIRS)) return Area.SHARED;
        return Area.OTHER;
    }

    private static boolean intersects(List<String> parts, Set<String> names) {
        return parts.stream().anyMatch(names::contains);
    }

    static String safePath(String value, UnaryOperator<String> redact) {
        if (value.isBlank() || value.length() > 500 || value.startsWith("/") || value.contains("\\")
                || value.endsWith("/") || value.chars().anyMatch(Character::isISOControl)) return "";
        for (String segment : value.split("/")) {
            if (segment.isBlank() || segment.equals(".") || segment.equals("..")) return "";
        }
        String clean = redact.apply(value);
        return clean.length() <= 500 && clean.chars().noneMatch(Character::isISOControl) ? clean : "";
    }
}
