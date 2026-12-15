package io.github.martinwitt.mcputils;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * OAuth 2.0 resource-server settings for MCP endpoints. Requests to the protected paths need a
 * valid bearer token from the configured issuer.
 *
 * <pre>
 * mcp:
 *   security:
 *     oauth:
 *       issuer-uri: https://keycloak.example.com/realms/private
 *       audience: https://my-mcp.example.com
 *       jwk-set-uri: <a href="http://keycloak.auth.svc:8080/realms/private/protocol/openid-connect/certs">http://keycloak.auth.svc:8080/realms/private/protocol/openid-connect/certs</a>  # optional
 *       enabled: false   # local development only; default true, startup fails if issuer/audience are missing
 * </pre>
 *
 * @param enabled set to {@code false} to switch authentication off (local development)
 * @param issuerUri expected {@code iss} claim and authorization server URL (Keycloak realm URL)
 * @param audience expected {@code aud} claim; also published as the protected resource identifier
 * @param jwkSetUri where to fetch signing keys; defaults to the Keycloak certs endpoint under the
 *     issuer
 * @param protectedPaths URL path prefixes that need a token; defaults to {@code /mcp} and {@code
 *     /sse}
 */
@ConfigurationProperties("mcp.security.oauth")
public record McpOAuthProperties(
        Boolean enabled,
        String issuerUri,
        String audience,
        String jwkSetUri,
        List<String> protectedPaths) {

    public McpOAuthProperties {
        if (protectedPaths == null) {
            protectedPaths = List.of("/mcp", "/sse");
        }
    }

    public String jwkSetUriOrDefault() {
        if (jwkSetUri != null && !jwkSetUri.isBlank()) {
            return jwkSetUri;
        }
        return issuerUri.replaceAll("/+$", "") + "/protocol/openid-connect/certs";
    }
}
