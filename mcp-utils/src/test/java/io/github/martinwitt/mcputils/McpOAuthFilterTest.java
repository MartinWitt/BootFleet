package io.github.martinwitt.mcputils;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;

/** Tests for {@link McpOAuthFilter}. */
class McpOAuthFilterTest {

    private static final String AUDIENCE = "https://mcp.example.com";
    private static final String ISSUER = "https://idp.example.com/realms/r";

    private McpOAuthFilter filter;

    @BeforeEach
    void setUp() {
        McpOAuthProperties properties = new McpOAuthProperties(null, ISSUER, AUDIENCE, null, null);
        JwtBearerTokenValidator validator =
                new JwtBearerTokenValidator(
                        token -> {
                            if (!"good-token".equals(token)) {
                                throw new BadJwtException("bad");
                            }
                            return Jwt.withTokenValue(token)
                                    .header("alg", "none")
                                    .subject("martin")
                                    .issuedAt(Instant.now())
                                    .expiresAt(Instant.now().plusSeconds(60))
                                    .build();
                        });
        filter = new McpOAuthFilter(properties, validator);
    }

    private MockHttpServletResponse call(String path, String authorization) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        if (authorization != null) {
            request.addHeader("Authorization", authorization);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void acceptsValidBearerToken() throws Exception {
        assertThat(call("/mcp", "Bearer good-token").getStatus()).isEqualTo(200);
    }

    @Test
    void bearerSchemeIsCaseInsensitive() throws Exception {
        assertThat(call("/mcp", "bearer good-token").getStatus()).isEqualTo(200);
    }

    @Test
    void rejectsInvalidTokenAndPointsToMetadata() throws Exception {
        MockHttpServletResponse response = call("/mcp", "Bearer bad");

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate"))
                .isEqualTo(
                        "Bearer resource_metadata=\""
                                + AUDIENCE
                                + "/.well-known/oauth-protected-resource\"");
    }

    @Test
    void rejectsMissingToken() throws Exception {
        assertThat(call("/mcp", null).getStatus()).isEqualTo(401);
    }

    @Test
    void rejectsNonBearerScheme() throws Exception {
        assertThat(call("/mcp", "Basic Zm9vOmJhcg==").getStatus()).isEqualTo(401);
    }

    @Test
    void protectsSsePathToo() throws Exception {
        assertThat(call("/sse", null).getStatus()).isEqualTo(401);
    }

    @Test
    void leavesOtherPathsOpen() throws Exception {
        assertThat(call("/actuator/health", null).getStatus()).isEqualTo(200);
    }

    @Test
    void servesProtectedResourceMetadataWithoutAuth() throws Exception {
        for (String path :
                List.of(
                        "/.well-known/oauth-protected-resource",
                        "/.well-known/oauth-protected-resource/mcp")) {
            MockHttpServletResponse response = call(path, null);

            assertThat(response.getStatus()).isEqualTo(200);
            assertThat(response.getContentAsString())
                    .contains("\"resource\": \"" + AUDIENCE + "\"")
                    .contains("\"authorization_servers\": [\"" + ISSUER + "\"]");
        }
    }
}
