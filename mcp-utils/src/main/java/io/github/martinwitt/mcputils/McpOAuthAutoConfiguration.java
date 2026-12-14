package io.github.martinwitt.mcputils;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Spring Boot autoconfiguration for OAuth security on MCP endpoints.
 *
 * <p>Active for every servlet web application with this module on the classpath, unless {@code
 * mcp.security.oauth.enabled=false}. It is fail-closed: the application does not start if {@code
 * issuer-uri} or {@code audience} is missing, so a forgotten setting cannot leave an MCP server
 * open.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = Type.SERVLET)
@ConditionalOnClass(OncePerRequestFilter.class)
@ConditionalOnProperty(
        prefix = "mcp.security.oauth",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@EnableConfigurationProperties(McpOAuthProperties.class)
public class McpOAuthAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public JwtBearerTokenValidator jwtBearerTokenValidator(McpOAuthProperties properties) {
        return JwtBearerTokenValidator.create(properties);
    }

    @Bean
    @ConditionalOnMissingBean
    public McpOAuthFilter mcpOAuthFilter(
            McpOAuthProperties properties, JwtBearerTokenValidator validator) {
        return new McpOAuthFilter(properties, validator);
    }

    @Bean
    @ConditionalOnMissingBean(name = "mcpOAuthFilterRegistration")
    public FilterRegistrationBean<McpOAuthFilter> mcpOAuthFilterRegistration(
            McpOAuthFilter filter) {
        FilterRegistrationBean<McpOAuthFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        return registration;
    }
}
