package com.example.stock.gateway;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.reactive.server.WebTestClient;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 网关的鉴权规则。测试里没有 Nacos、后端服务也没启动：通过了鉴权的请求会因为找不到实例返回 503，
 * 所以“503”在这里表示“放行了”。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.cloud.nacos.discovery.enabled=false",
        "spring.cloud.nacos.config.enabled=false",
        "spring.cloud.discovery.enabled=false",
        "spring.config.import=",
        // CI 里没有 Nacos：不从 Nacos 读 Sentinel 规则（这里只测鉴权）
        "spring.cloud.sentinel.datasource.gw-flow.nacos.server-addr=",
        "spring.cloud.sentinel.enabled=false",
        "gateway.auth.jwt-secret=" + GatewaySecurityTest.SECRET})
@AutoConfigureWebTestClient
class GatewaySecurityTest {

    static final String SECRET = "test-secret-test-secret-test-secret-0123456789";

    @Autowired
    WebTestClient client;

    private static String token(String sub, String scope, Instant exp) {
        NimbusJwtEncoder enc = new NimbusJwtEncoder(new ImmutableSecret<>(
                new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256")));
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder().subject(sub).issuedAt(exp.minusSeconds(3600)).expiresAt(exp);
        if (scope != null) {
            claims.claim("scope", scope);
        }
        return enc.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
                .getTokenValue();
    }

    private static String valid(String sub, String scope) {
        return token(sub, scope, Instant.now().plusSeconds(600));
    }

    @Test
    void publicApiNeedsNoToken() {
        client.get().uri("/api/stocks").exchange().expectStatus().isEqualTo(503);
        client.get().uri("/api/backtests/strategies").exchange().expectStatus().isEqualTo(503);
    }

    @Test
    void userApiNeedsToken() {
        client.post().uri("/api/backtests").exchange().expectStatus().isUnauthorized()
                .expectBody().jsonPath("$.code").isEqualTo(40100);
        client.get().uri("/api/watchlist").header("X-User-Id", "1").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/watchlist").headers(h -> h.setBearerAuth(valid("901", null)))
                .exchange().expectStatus().isEqualTo(503);
    }

    @Test
    void badTokensRejected() {
        client.get().uri("/api/watchlist").headers(h -> h.setBearerAuth(token("901", null, Instant.now().minusSeconds(600))))
                .exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/watchlist").headers(h -> h.setBearerAuth(valid("901", null) + "x"))
                .exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/watchlist").headers(h -> h.setBearerAuth(valid("alice", null)))
                .exchange().expectStatus().isUnauthorized();
    }

    @Test
    void adminApiNeedsAdminScope() {
        client.post().uri("/api/collect/daily").headers(h -> h.setBearerAuth(valid("901", null)))
                .exchange().expectStatus().isForbidden().expectBody().jsonPath("$.code").isEqualTo(40300);
        client.post().uri("/api/filings/sync").headers(h -> h.setBearerAuth(valid("901", null)))
                .exchange().expectStatus().isForbidden();
        client.post().uri("/api/collect/daily").headers(h -> h.setBearerAuth(valid("1", "admin")))
                .exchange().expectStatus().isEqualTo(503);
    }

    @Test
    void internalApiHidden() {
        for (String p : new String[]{"/internal/market/collect-targets", "//internal/market/x", "/INTERNAL/market",
                "/api/../internal/market", "/%69nternal/market"}) {
            client.get().uri(java.net.URI.create(p)).headers(h -> h.setBearerAuth(valid("1", "admin")))
                    .exchange().expectStatus().isNotFound();
        }
    }

    @Test
    void pathNormalization() {
        assertThat(InternalPathBlockFilter.isInternal("/api/stocks")).isFalse();
        assertThat(InternalPathBlockFilter.isInternal("/api/stocks/../../internal/x")).isTrue();
        assertThat(InternalPathBlockFilter.isInternal("/a\\internal")).isTrue();
    }
}
