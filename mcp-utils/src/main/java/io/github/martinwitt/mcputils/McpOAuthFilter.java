package io.github.martinwitt.mcputils;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Servlet filter that requires an OAuth bearer token on protected MCP/SSE endpoints and publishes
 * the RFC 9728 protected-resource metadata so MCP clients can discover the authorization server.
 *
 * <p>Requests to any path in {@link McpOAuthProperties#protectedPaths()} must carry {@code
 * Authorization: Bearer <jwt>}. Otherwise the filter answers {@code 401} with a {@code
 * WWW-Authenticate} header pointing at the metadata document.
 */
public class McpOAuthFilter extends OncePerRequestFilter {

    private static final Logger mcpOAuthFilterLogger =
            LoggerFactory.getLogger(McpOAuthFilter.class);

    static final String METADATA_PATH = "/.well-known/oauth-protected-resource";

    private final McpOAuthProperties properties;
    private final JwtBearerTokenValidator validator;

    public McpOAuthFilter(McpOAuthProperties properties, JwtBearerTokenValidator validator) {
        this.properties = properties;
        this.validator = validator;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String path = request.getServletPath();

        if (path.startsWith(METADATA_PATH)) {
            writeProtectedResourceMetadata(response);
            return;
        }

        if (isProtectedPath(path) && !hasValidToken(request)) {
            mcpOAuthFilterLogger.warn(
                    "Rejected request to {} – missing or invalid bearer token", path);
            response.setHeader(
                    "WWW-Authenticate",
                    "Bearer resource_metadata=\"" + properties.audience() + METADATA_PATH + "\"");
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");
            response.getWriter()
                    .write("{\"error\": \"Unauthorized\", \"message\": \"Bearer token required\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean hasValidToken(HttpServletRequest request) {
        String authorization = request.getHeader("Authorization");
        return authorization != null
                && authorization.regionMatches(true, 0, "Bearer ", 0, 7)
                && validator.isValid(authorization.substring(7).trim());
    }

    /** RFC 9728: tells clients which authorization server issues tokens for this resource. */
    private void writeProtectedResourceMetadata(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter()
                .write(
                        "{\"resource\": \"%s\", \"authorization_servers\": [\"%s\"],"
                                        .formatted(properties.audience(), properties.issuerUri())
                                + " \"bearer_methods_supported\": [\"header\"]}");
    }

    private boolean isProtectedPath(String path) {
        return properties.protectedPaths().stream().anyMatch(path::startsWith);
    }
}
