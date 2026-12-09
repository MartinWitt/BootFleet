package io.github.martinwitt.imagedetector.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class UpdatePullRequestServiceTest {
    private static final String CHART =
            """
            apiVersion: v2
            version: 1.0.0
            dependencies:
              - name: redis
                version: "1.2.3" # pinned
                repository: https://example.org
              - name: postgres
                version: 1.2.3
                repository: https://example.org
            """;

    @Test
    void bumpsOnlyTheNamedDependencyAndKeepsFormatting() {
        String out = UpdatePullRequestService.bumpVersion(CHART, "redis", "1.2.3", "2.0.0");
        assertThat(out)
                .contains("version: \"2.0.0\" # pinned")
                .contains("name: postgres\n    version: 1.2.3")
                .contains("version: 1.0.0");
    }

    @Test
    void failsWhenVersionDoesNotMatch() {
        assertThatThrownBy(
                        () ->
                                UpdatePullRequestService.bumpVersion(
                                        CHART, "redis", "9.9.9", "2.0.0"))
                .isInstanceOf(IllegalStateException.class);
    }
}
