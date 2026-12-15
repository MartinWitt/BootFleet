package io.github.martinwitt.mcpoauthproxy;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Reverse proxy for MCP servers without OAuth support. mcp-utils validates the Keycloak bearer
 * token and serves the protected-resource metadata; the gateway route forwards everything to the
 * upstream MCP server (see application.yaml).
 */
@SpringBootApplication
public class McpOAuthProxyApplication {

    public static void main(String[] args) {
        SpringApplication.run(McpOAuthProxyApplication.class, args);
    }
}
