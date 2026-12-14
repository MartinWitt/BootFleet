package io.github.martinwitt.mcputils;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/** Tests for {@link JwtBearerTokenValidator} with a locally generated RSA key. */
class JwtBearerTokenValidatorTest {

    private static final String ISSUER = "https://idp.example.com/realms/r";
    private static final String AUDIENCE = "https://mcp.example.com";

    private static JwtEncoder encoder;
    private static JwtBearerTokenValidator validator;

    @BeforeAll
    static void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        var pair = generator.generateKeyPair();
        RSAKey key =
                new RSAKey.Builder((RSAPublicKey) pair.getPublic())
                        .privateKey((RSAPrivateKey) pair.getPrivate())
                        .build();
        encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
        NimbusJwtDecoder decoder =
                NimbusJwtDecoder.withPublicKey((RSAPublicKey) pair.getPublic()).build();
        decoder.setJwtValidator(JwtBearerTokenValidator.validator(ISSUER, AUDIENCE));
        validator = new JwtBearerTokenValidator(decoder);
    }

    private static String token(String issuer, List<String> audience, Instant expiresAt) {
        JwtClaimsSet claims =
                JwtClaimsSet.builder()
                        .issuer(issuer)
                        .audience(audience)
                        .subject("martin")
                        .issuedAt(Instant.now().minusSeconds(600))
                        .expiresAt(expiresAt)
                        .build();
        return encoder.encode(
                        JwtEncoderParameters.from(
                                JwsHeader.with(
                                                org.springframework.security.oauth2.jose.jws
                                                        .SignatureAlgorithm.RS256)
                                        .build(),
                                claims))
                .getTokenValue();
    }

    @Test
    void acceptsValidToken() {
        assertThat(
                        validator.isValid(
                                token(ISSUER, List.of(AUDIENCE), Instant.now().plusSeconds(300))))
                .isTrue();
    }

    @Test
    void rejectsWrongAudience() {
        assertThat(
                        validator.isValid(
                                token(
                                        ISSUER,
                                        List.of("https://other"),
                                        Instant.now().plusSeconds(300))))
                .isFalse();
    }

    @Test
    void rejectsWrongIssuer() {
        assertThat(
                        validator.isValid(
                                token(
                                        "https://evil",
                                        List.of(AUDIENCE),
                                        Instant.now().plusSeconds(300))))
                .isFalse();
    }

    @Test
    void rejectsExpiredToken() {
        assertThat(
                        validator.isValid(
                                token(ISSUER, List.of(AUDIENCE), Instant.now().minusSeconds(300))))
                .isFalse();
    }

    @Test
    void rejectsGarbage() {
        assertThat(validator.isValid("not-a-jwt")).isFalse();
    }
}
