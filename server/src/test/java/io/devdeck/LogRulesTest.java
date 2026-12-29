package io.devdeck;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class LogRulesTest {
    @ParameterizedTest
    @CsvSource(value = {
        "JAVA_COMPILATION|[ERROR] /src/Main.java:[10,9] cannot find symbol",
        "MAVEN_DEPENDENCY|[ERROR] Could not resolve dependencies for project sample",
        "TEST_FAILURE|Tests run: 17, Failures: 0, Errors: 2, Skipped: 0",
        "SPRING_BOOT|UnsatisfiedDependencyException: Error creating bean with name orderService",
        "VUE_VITE|[vite:import-analysis] Failed to resolve import \"./Missing.vue\"",
        "TYPESCRIPT|src/main.ts(10,2): error TS2345: Invalid argument",
        "NPM|npm error code ERESOLVE",
        "NODE|FATAL ERROR: Reached heap limit Allocation failed - JavaScript heap out of memory",
        "GIT_CHECKOUT|ERROR: Couldn't find any revision to build. Verify the repository and branch configuration for this job.",
        "NETWORK|ERROR: failed to solve: HEAD https://registry.example/v2/base/manifests/tag: dial tcp 192.0.2.1:443: connect: connection refused",
        "DOCKER|ERROR: failed to solve: manifest unknown",
        "JENKINS|hudson.remoting.ChannelClosedException: agent offline",
        "NETWORK|fatal: SSL certificate problem: certificate verify failed",
    }, delimiter = '|')
    void classifiesKnownFailureLines(String category, String line) {
        var result = LogRules.firstMatch(line).orElseThrow();
        assertThat(result.category()).isEqualTo(category);
        assertThat(result.excerpt()).isEqualTo(line);
    }

    @Test
    void ignoresShellEchoAndBuildSummaryAndReturnsFirstConcreteLine() {
        var match = LogRules.firstMatch("""
            + echo 'cannot find symbol'
            [INFO] Tests run: 2, Failures: 0, Errors: 0
            [ERROR] BUILD FAILURE
            [ERROR] /src/Main.java:[7,2] cannot find symbol
            [ERROR] Could not resolve dependencies for project downstream
            """).orElseThrow();
        assertThat(match.category()).isEqualTo("JAVA_COMPILATION");
        assertThat(match.excerpt()).contains("/src/Main.java:[7,2]");
        assertThat(LogRules.firstMatch("script returned exit code 1\nFinished: FAILURE")).isEmpty();
    }

    @Test
    void stripsAnsiAndBoundsTheExcerpt() {
        var match = LogRules.firstMatch("\u001b[31m[ERROR]\u001b[0m cannot find symbol" + "字".repeat(800)).orElseThrow();
        assertThat(match.excerpt()).doesNotContain("\u001b").endsWith("…").hasSize(481);
    }
}
