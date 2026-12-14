package io.github.martinwitt.mcputils;

import java.util.Collection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/** Validates JWT access tokens: signature (JWKS), issuer, expiry and audience. */
public class JwtBearerTokenValidator {

    private static final Logger logger = LoggerFactory.getLogger(JwtBearerTokenValidator.class);

    private final JwtDecoder decoder;

    public JwtBearerTokenValidator(JwtDecoder decoder) {
        this.decoder = decoder;
    }

    /** Keys are fetched lazily on the first token, so startup does not depend on the IdP. */
    public static JwtBearerTokenValidator create(McpOAuthProperties properties) {
        if (isBlank(properties.issuerUri()) || isBlank(properties.audience())) {
            throw new IllegalStateException(
                    "mcp.security.oauth.issuer-uri and mcp.security.oauth.audience must be set"
                            + " (or mcp.security.oauth.enabled=false for local development)");
        }
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withJwkSetUri(properties.jwkSetUriOrDefault()).build();
        decoder.setJwtValidator(validator(properties.issuerUri(), properties.audience()));
        return new JwtBearerTokenValidator(decoder);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    static OAuth2TokenValidator<Jwt> validator(String issuer, String audience) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtClaimValidator<Collection<String>>(
                        JwtClaimNames.AUD, aud -> aud != null && aud.contains(audience)));
    }

    public boolean isValid(String token) {
        try {
            decoder.decode(token);
            return true;
        } catch (JwtException e) {
            logger.debug("Rejected bearer token: {}", e.getMessage());
            return false;
        }
    }
}
