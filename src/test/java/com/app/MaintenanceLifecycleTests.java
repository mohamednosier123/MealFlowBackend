package com.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.Role;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The maintenance request walks its whole road: raised, handed to a workshop, priced by the workshop, chosen, approved,
 * finished, confirmed and paid. Every step is a role that has to be able to do it, which is exactly what was broken: a
 * request arrived with no vendor, the workshop was refused its own price, and the person who raised it was told he
 * could not call it off.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class MaintenanceLifecycleTests {

    private static final String PASSWORD = "password-12345";
    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");

    @Value("${local.server.port}") int port;
    @Autowired CompanyApi companyApi;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void aRequestWalksFromRaisedToPaid() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Fin", "fin@" + s + ".test", PASSWORD, null, Set.of(Role.FINANCE_ADMIN)));
        EmployeeView workshop = companyApi.addEmployee(company.id(),
                new AddEmployeeCommand("Workshop", "workshop@" + s + ".test", PASSWORD, null, Set.of(Role.VENDOR_MANAGER)));
        String admin = login("admin@" + s + ".test");
        String eve = login("eve@" + s + ".test");
        String fin = login("fin@" + s + ".test");
        String vendor = login("workshop@" + s + ".test");

        HttpResponse<String> created = post("/api/v1/vendors", admin, "{\"name\":\"Workshop\",\"type\":\"MAINTENANCE\"}");
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        String vendorId = first(created.body(), "\"id\":\"([0-9a-f-]{36})\"");
        assertThat(post("/api/v1/vendors/" + vendorId + "/managers", admin, "{\"employeeId\":\"" + workshop.id() + "\"}").statusCode())
                .isEqualTo(201);

        HttpResponse<String> raised = post("/api/v1/maintenance/requests", eve, "{\"title\":\"Broken tap\"}");
        assertThat(raised.statusCode()).as(raised.body()).isEqualTo(201);
        String id = first(raised.body(), "\"id\":\"([0-9a-f-]{36})\"");
        assertThat(raised.body()).contains("\"status\":\"REQUESTED\"");

        // the administrator hands it to the workshop without a separate approval step first
        HttpResponse<String> assigned = post("/api/v1/maintenance/requests/" + id + "/assign", admin,
                "{\"vendorId\":\"" + vendorId + "\",\"visitAt\":\"" + OffsetDateTime.now().plusDays(1) + "\"}");
        assertThat(assigned.statusCode()).as(assigned.body()).isEqualTo(200);
        assertThat(assigned.body()).contains("\"status\":\"ASSIGNED\"");

        // the workshop sends its own price: it is invited, so it is not refused
        HttpResponse<String> quoted = post("/api/v1/maintenance/requests/" + id + "/quote", vendor, "{\"amount\":100,\"note\":\"tap and pipe\"}");
        assertThat(quoted.statusCode()).as(quoted.body()).isEqualTo(200);
        assertThat(quoted.body()).contains("\"status\":\"QUOTED\"");
        String offerId = first(quoted.body(), "\"offers\":\\[\\{\"id\":\"([0-9a-f-]{36})\"");

        assertThat(post("/api/v1/maintenance/requests/" + id + "/offers/" + offerId + "/select", admin, null).statusCode()).isEqualTo(200);
        // the price is accepted by whoever raised the request, not by an administrator
        HttpResponse<String> byAdmin = post("/api/v1/maintenance/requests/" + id + "/approve-price", admin, null);
        assertThat(byAdmin.statusCode()).as(byAdmin.body()).isEqualTo(409);
        assertThat(byAdmin.body()).contains("NOT_ALLOWED");
        HttpResponse<String> priced = post("/api/v1/maintenance/requests/" + id + "/approve-price", eve, null);
        assertThat(priced.statusCode()).as(priced.body()).isEqualTo(200);
        assertThat(priced.body()).contains("\"status\":\"PRICE_APPROVED\"");

        HttpResponse<String> done = post("/api/v1/maintenance/requests/" + id + "/complete", vendor, "{}");
        assertThat(done.statusCode()).as(done.body()).isEqualTo(200);
        assertThat(done.body()).contains("\"status\":\"DONE\"");

        assertThat(post("/api/v1/maintenance/requests/" + id + "/confirm", admin, null).statusCode()).isEqualTo(200);
        HttpResponse<String> paid = post("/api/v1/maintenance/requests/" + id + "/paid", fin, null);
        assertThat(paid.statusCode()).as(paid.body()).isEqualTo(200);
        assertThat(paid.body()).contains("\"status\":\"PAID\"");
    }

    /** A request raised with a workshop named is invited in the same breath, instead of arriving with nothing to move. */
    @Test
    void aRequestRaisedWithAWorkshopIsAlreadyOnItsWay() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        String admin = login("admin@" + s + ".test");
        String eve = login("eve@" + s + ".test");
        HttpResponse<String> created = post("/api/v1/vendors", admin, "{\"name\":\"Workshop\",\"type\":\"MAINTENANCE\"}");
        String vendorId = first(created.body(), "\"id\":\"([0-9a-f-]{36})\"");

        HttpResponse<String> raised = post("/api/v1/maintenance/requests", eve,
                "{\"title\":\"Leaking pipe\",\"vendorId\":\"" + vendorId + "\"}");
        assertThat(raised.statusCode()).as(raised.body()).isEqualTo(201);
        assertThat(raised.body())
                .contains("\"status\":\"ASSIGNED\"")
                .contains("\"vendorId\":\"" + vendorId + "\"");
    }

    /** The person who reported the fault can withdraw it, and an unrelated employee cannot. */
    @Test
    void thePersonWhoRaisedTheFaultCanCallItOff() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Sam", "sam@" + s + ".test", PASSWORD, null));
        String eve = login("eve@" + s + ".test");
        String sam = login("sam@" + s + ".test");

        String id = first(post("/api/v1/maintenance/requests", eve, "{\"title\":\"Broken tap\"}").body(), "\"id\":\"([0-9a-f-]{36})\"");
        HttpResponse<String> refused = post("/api/v1/maintenance/requests/" + id + "/cancel", sam, "{\"reason\":\"not mine\"}");
        assertThat(refused.statusCode()).isEqualTo(409);
        assertThat(refused.body()).contains("NOT_ALLOWED");

        HttpResponse<String> cancelled = post("/api/v1/maintenance/requests/" + id + "/cancel", eve, "{\"reason\":\"fixed it myself\"}");
        assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
        assertThat(cancelled.body()).contains("\"status\":\"CANCELLED\"");
    }

    private static String uniq() { return UUID.randomUUID().toString().substring(0, 8); }

    private static String first(String body, String regex) {
        Matcher m = Pattern.compile(regex).matcher(body);
        assertThat(m.find()).as("body=" + body).isTrue();
        return m.group(1);
    }

    private String login(String email) throws Exception {
        HttpResponse<String> r = send("/api/v1/auth/login", null, "POST",
                "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        Matcher m = TOKEN.matcher(r.body());
        assertThat(m.find()).as("login status=" + r.statusCode() + " body=" + r.body()).isTrue();
        return m.group(1);
    }

    private HttpResponse<String> post(String path, String token, String json) throws Exception {
        return send(path, token, "POST", json == null ? "{}" : json);
    }

    private HttpResponse<String> send(String path, String token, String method, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
