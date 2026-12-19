package com.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.RegisterCompanyCommand;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** End to end against a real PostgreSQL (Testcontainers; Docker must be running). */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class TenantIsolationTests {

    private static final String PASSWORD = "password-12345";
    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");

    @Value("${local.server.port}") int port;
    @Autowired CompanyApi companyApi;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void companyAdminSeesOnlyEmployeesOfOwnTenant() throws Exception {
        String a = uniq(), b = uniq();
        register("Company A", a);
        register("Company B", b);

        HttpResponse<String> response = get("/api/v1/employees", login("admin@" + a + ".test", PASSWORD));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("admin@" + a + ".test").doesNotContain("admin@" + b + ".test");
    }

    @Test
    void employeeSeesOwnProfileButCannotListEmployees() throws Exception {
        String a = uniq();
        CompanyView company = register("Company A", a);
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + a + ".test", PASSWORD, null));
        String token = login("eve@" + a + ".test", PASSWORD);

        assertThat(get("/api/v1/employees/me", token).statusCode()).isEqualTo(200);
        assertThat(get("/api/v1/employees", token).statusCode()).isEqualTo(403);
    }

    @Test
    void protectedEndpointsRequireAToken() throws Exception {
        assertThat(get("/api/v1/employees/me", null).statusCode()).isEqualTo(401);
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        String a = uniq();
        register("Company A", a);
        HttpResponse<String> r = post("/api/v1/auth/login",
                "{\"email\":\"admin@" + a + ".test\",\"password\":\"wrong-password\"}");
        assertThat(r.statusCode()).isEqualTo(401);
    }

    // ---- helpers ----

    private CompanyView register(String name, String suffix) {
        return companyApi.registerCompany(new RegisterCompanyCommand(name, "Admin " + suffix, "admin@" + suffix + ".test", PASSWORD));
    }

    private static String uniq() { return UUID.randomUUID().toString().substring(0, 8); }

    private String login(String email, String password) throws Exception {
        HttpResponse<String> r = post("/api/v1/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
        assertThat(r.statusCode()).as("login body: " + r.body()).isEqualTo(200);
        Matcher m = TOKEN.matcher(r.body());
        assertThat(m.find()).isTrue();
        return m.group(1);
    }

    private HttpResponse<String> post(String path, String json) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path, String token) throws Exception {
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (token != null) req.header("Authorization", "Bearer " + token);
        return http.send(req.GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}
