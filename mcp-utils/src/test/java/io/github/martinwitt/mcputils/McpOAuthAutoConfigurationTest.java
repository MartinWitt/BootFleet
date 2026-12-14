package io.github.martinwitt.mcputils;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

/** Tests for {@link McpOAuthAutoConfiguration}. */
class McpOAuthAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner =
            new WebApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(McpOAuthAutoConfiguration.class));

    @Test
    void activatesWithIssuerAndAudience() {
        contextRunner
                .withPropertyValues(
                        "mcp.security.oauth.issuer-uri=https://idp.example.com/realms/r",
                        "mcp.security.oauth.audience=https://mcp.example.com")
                .run(
                        ctx -> {
                            assertThat(ctx).hasSingleBean(McpOAuthFilter.class);
                            assertThat(ctx).hasSingleBean(JwtBearerTokenValidator.class);
                            assertThat(ctx).hasBean("mcpOAuthFilterRegistration");
                        });
    }

    @Test
    void failsToStartWhenIssuerOrAudienceMissing() {
        contextRunner.run(
                ctx ->
                        assertThat(ctx)
                                .hasFailed()
                                .getFailure()
                                .hasStackTraceContaining("mcp.security.oauth.issuer-uri"));
    }

    @Test
    void canBeDisabledForLocalDevelopment() {
        contextRunner
                .withPropertyValues("mcp.security.oauth.enabled=false")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(McpOAuthFilter.class));
    }
}
