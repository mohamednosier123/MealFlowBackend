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

/**
 * What a refusal looks like on the wire: a machine code the app translates, and no English sentence a person would have
 * to read. The text stays for the logs; the code is what a screen is allowed to use.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class ErrorContractTests {

    private static final String PASSWORD = "password-12345";
    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");

    @Value("${local.server.port}") int port;
    @Autowired CompanyApi companyApi;
    private final HttpClient http = HttpClient.newHttpClient();

    /** A body the server refuses names the field and what is wrong with it, in codes - never the framework's English. */
    @Test
    void aRejectedBodyCarriesAFieldCodeAndNoEnglishSentence() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        HttpResponse<String> r = send("/api/v1/orders", login("eve@" + s + ".test"), "POST", "{}");
        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(r.body())
                .contains("\"code\":\"VALIDATION_FAILED\"")
                .contains("\"code\":\"REQUIRED\"")
                .doesNotContain("must not be null");
    }

    /** A role that may not read an area is told so by a code, whatever sentence the framework would have written. */
    @Test
    void aForbiddenCallCarriesTheForbiddenCode() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        HttpResponse<String> r = get("/api/v1/admin/audit", login("eve@" + s + ".test"));
        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(r.body()).contains("\"code\":\"FORBIDDEN\"");
    }

    /** A record that is not there is its own code, so the app can say "this order is not there" and not "wrong address". */
    @Test
    void aMissingOrderCarriesItsOwnCode() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        HttpResponse<String> r = get("/api/v1/orders/" + UUID.randomUUID(), login("eve@" + s + ".test"));
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.body()).contains("\"code\":\"ORDER_NOT_FOUND\"");
    }

    private static String uniq() { return UUID.randomUUID().toString().substring(0, 8); }

    private String login(String email) throws Exception {
        HttpResponse<String> r = send("/api/v1/auth/login", null, "POST",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        Matcher m = TOKEN.matcher(r.body());
        assertThat(m.find()).as("login status=" + r.statusCode() + " body=" + r.body()).isTrue();
        return m.group(1);
    }

    private HttpResponse<String> get(String path, String token) throws Exception { return send(path, token, "GET", null); }

    private HttpResponse<String> send(String path, String token, String method, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
