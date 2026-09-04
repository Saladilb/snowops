package com.snowops.integration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SecurityBoundaryIT {
    private static final String METRICS_TOKEN = "security-boundary-metrics-token-000000000000000000000000";

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgis/postgis:17-3.5")
        .withDatabaseName("snowops_security_it")
        .withUsername("snowops")
        .withPassword("snowops");

    @LocalServerPort
    int port;

    private UUID allowedSettlement;
    private UUID deniedSettlement;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("snowops.frontend-origin", () -> "http://localhost:5173");
        registry.add("snowops.metrics.bearer-token", () -> METRICS_TOKEN);
    }

    @BeforeEach
    void seedScopedViewer() throws Exception {
        UUID organizationId = UUID.randomUUID();
        allowedSettlement = UUID.randomUUID();
        deniedSettlement = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        try (Connection connection = DriverManager.getConnection(
            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            connection.createStatement().executeUpdate("delete from user_memberships where user_id in (select id from user_accounts where username='security-viewer')");
            connection.createStatement().executeUpdate("delete from user_accounts where username='security-viewer'");
            connection.createStatement().executeUpdate("insert into organizations(id,name,type) values ('" + organizationId + "','Security Org','KP')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + allowedSettlement + "','" + organizationId + "','Allowed Settlement','UTC',55,49,15,'security-allowed-" + allowedSettlement + "')");
            connection.createStatement().executeUpdate("insert into settlements(id,organization_id,name,timezone,map_center_lat,map_center_lon,map_zoom,public_slug) values ('"
                + deniedSettlement + "','" + organizationId + "','Denied Settlement','UTC',55,49,15,'security-denied-" + deniedSettlement + "')");
            connection.createStatement().executeUpdate("insert into user_accounts(id,username,password_hash,active) values ('"
                + userId + "','security-viewer','{noop}security-test-password',true)");
            connection.createStatement().executeUpdate("insert into user_memberships(user_id,settlement_id,role,active) values ('"
                + userId + "','" + allowedSettlement + "','SETTLEMENT_VIEWER',true)");
        }
    }

    @Test
    void authenticatedViewerCannotCrossSettlementBoundaryOrOpenAdminDiagnostics() throws Exception {
        HttpClient client = login("security-viewer", "security-test-password");

        assertThat(get(client, "/api/settlements/" + allowedSettlement + "/road-segments").statusCode()).isEqualTo(200);
        assertThat(get(client, "/api/settlements/" + deniedSettlement + "/road-segments").statusCode()).isEqualTo(403);
        assertThat(get(client, "/api/admin/system/diagnostics").statusCode()).isEqualTo(403);
    }

    @Test
    void administrativeMutationWithoutCsrfIsRejected() throws Exception {
        HttpClient admin = login("admin", "snowops-demo");
        HttpRequest request = HttpRequest.newBuilder(uri("/api/settlements"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""
                {"organizationId":"00000000-0000-0000-0000-000000000001","name":"No CSRF","timezone":"UTC","mapCenterLat":55,"mapCenterLon":49,"mapZoom":15,"publicSlug":"no-csrf"}
                """))
            .build();

        assertThat(admin.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
    }

    @Test
    void prometheusEndpointRequiresDedicatedBearerTokenAtApplicationBoundary() throws Exception {
        HttpClient client = HttpClient.newHttpClient();
        assertThat(get(client, "/actuator/prometheus").statusCode()).isEqualTo(401);

        HttpRequest authorized = HttpRequest.newBuilder(uri("/actuator/prometheus"))
            .header("Authorization", "Bearer " + METRICS_TOKEN)
            .GET().build();
        HttpResponse<String> response = client.send(authorized, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("jvm_");
    }

    private HttpClient login(String username, String password) throws Exception {
        CookieManager cookies = new CookieManager();
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        HttpRequest request = HttpRequest.newBuilder(uri("/api/auth/login"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(
                "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
            .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return client;
    }

    private HttpResponse<String> get(HttpClient client, String path) throws Exception {
        return client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
