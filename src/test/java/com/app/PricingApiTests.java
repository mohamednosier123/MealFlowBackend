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

/** End to end against PostgreSQL: admin configures a policy, an employee gets an exact quote, other tenants are unaffected. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class PricingApiTests {

    private static final String PASSWORD = "password-12345";
    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");
    private static final String QUOTE = "{\"lines\":[{\"lineId\":\"a\",\"serviceType\":\"EXTERNAL_ORDER\",\"itemId\":\"i\",\"total\":100}],\"deliveryFee\":10}";

    @Value("${local.server.port}") int port;
    @Autowired CompanyApi companyApi;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void employeeGetsTheTenantsPolicyAppliedAndAnotherTenantDoesNot() throws Exception {
        String a = uniq(), b = uniq();
        CompanyView companyA = companyApi.registerCompany(new RegisterCompanyCommand("A", "Admin A", "admin@" + a + ".test", PASSWORD));
        CompanyView companyB = companyApi.registerCompany(new RegisterCompanyCommand("B", "Admin B", "admin@" + b + ".test", PASSWORD));
        companyApi.addEmployee(companyA.id(), new AddEmployeeCommand("Eve", "eve@" + a + ".test", PASSWORD, null));
        companyApi.addEmployee(companyB.id(), new AddEmployeeCommand("Bob", "bob@" + b + ".test", PASSWORD, null));

        String adminA = login("admin@" + a + ".test");
        HttpResponse<String> created = post("/api/v1/subsidy-policies", adminA,
                "{\"name\":\"20% all\",\"scope\":\"COMPANY\",\"kind\":\"PERCENTAGE\",\"value\":20}");
        assertThat(created.statusCode()).as("body: " + created.body()).isEqualTo(201);

        HttpResponse<String> quote = post("/api/v1/quotes", login("eve@" + a + ".test"), QUOTE);
        assertThat(quote.statusCode()).isEqualTo(200);
        assertThat(quote.body()).contains("\"totalSubsidy\":{\"amount\":\"20.00\"").contains("\"employeePays\":{\"amount\":\"90.00\"");

        HttpResponse<String> other = post("/api/v1/quotes", login("bob@" + b + ".test"), QUOTE);
        assertThat(other.body()).contains("\"totalSubsidy\":{\"amount\":\"0.00\"");
    }

    @Test
    void ordinaryEmployeesCannotManagePolicies() throws Exception {
        String a = uniq();
        CompanyView c = companyApi.registerCompany(new RegisterCompanyCommand("A", "Admin", "admin@" + a + ".test", PASSWORD));
        companyApi.addEmployee(c.id(), new AddEmployeeCommand("Eve", "eve@" + a + ".test", PASSWORD, null));
        HttpResponse<String> r = post("/api/v1/subsidy-policies", login("eve@" + a + ".test"),
                "{\"name\":\"x\",\"scope\":\"COMPANY\",\"kind\":\"PERCENTAGE\",\"value\":20}");
        assertThat(r.statusCode()).as("body: " + r.body()).isEqualTo(403);
    }

    private static String uniq() { return UUID.randomUUID().toString().substring(0, 8); }

    private String login(String email) throws Exception {
        HttpResponse<String> r = post("/api/v1/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        Matcher m = TOKEN.matcher(r.body());
        assertThat(m.find()).as("login status=" + r.statusCode() + " body=" + r.body()).isTrue();
        return m.group(1);
    }

    private HttpResponse<String> post(String path, String token, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        return http.send(b.POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
    }
}
