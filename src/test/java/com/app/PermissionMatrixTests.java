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
 * Who may reach what, one row per role. These are the doors a role was never meant to open: the coordinator reading the
 * office's money, the driver walking into the maintenance queue, the supplier reading the company's queue, and the
 * driver who still reads and votes in a poll but does not put one to the company in his own name.
 *
 * <p>Every case is the refusal itself, not the absence of a button: the app hides a screen, the server has to say no.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class PermissionMatrixTests {

    private static final String PASSWORD = "password-12345";
    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");

    @Value("${local.server.port}") int port;
    @Autowired CompanyApi companyApi;
    private final HttpClient http = HttpClient.newHttpClient();

    /** The coordinator reads the queue an order moves through, and never the employee's money or a refund. */
    @Test
    void theCoordinatorReadsTheOfficeQueueAndIsRefusedEveryAccountAndRefund() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        EmployeeView coord = companyApi.addEmployee(company.id(),
                new AddEmployeeCommand("Coordinator", "coord@" + s + ".test", PASSWORD, null, Set.of(Role.SERVICE_COORDINATOR)));
        String token = login("coord@" + s + ".test");

        // the queue is his to read
        assertThat(get("/api/v1/office/provider/orders", token).statusCode()).isEqualTo(200);
        assertThat(get("/api/v1/office/provider/requests", token).statusCode()).isEqualTo(200);

        // the credit, the reimbursements and every employee account are not
        assertThat(get("/api/v1/office/provider/credit", token).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/office/provider/reimbursements", token).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/office/provider/accounts", token).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/office/accounts/" + coord.id(), token).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/office/accounts/" + coord.id() + "/statements", token).statusCode()).isEqualTo(403);
        assertThat(post("/api/v1/office/accounts/" + coord.id() + "/payments", token,
                "{\"amount\":10,\"method\":\"CASH\",\"idempotencyKey\":\"p-" + s + "\"}").statusCode()).isEqualTo(403);

        // and no refund or settlement, which are the finance desk's
        assertThat(post("/api/v1/office/admin/orders/" + UUID.randomUUID() + "/refund", token,
                "{\"amount\":1,\"reason\":\"x\",\"idempotencyKey\":\"r1-" + s + "\"}").statusCode()).isEqualTo(403);
        assertThat(post("/api/v1/office/admin/requests/" + UUID.randomUUID() + "/refund", token,
                "{\"amount\":1,\"reason\":\"x\",\"idempotencyKey\":\"r2-" + s + "\"}").statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/office/admin/settlements", token).statusCode()).isEqualTo(403);
    }

    /** The coordinator reads the maintenance queue and presses nothing in it; the office boy and the admin move it. */
    @Test
    void theCoordinatorOnlyReadsMaintenanceWhileTheOfficeBoyAndTheAdminMoveIt() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(company.id(),
                new AddEmployeeCommand("Coordinator", "coord@" + s + ".test", PASSWORD, null, Set.of(Role.SERVICE_COORDINATOR)));
        companyApi.addEmployee(company.id(),
                AddEmployeeCommand.staff("Office boy", "officeboy@" + s + ".test", PASSWORD, Role.OFFICE_PROVIDER));
        String admin = login("admin@" + s + ".test");
        String coord = login("coord@" + s + ".test");
        String officeBoy = login("officeboy@" + s + ".test");

        assertThat(get("/api/v1/maintenance/requests", coord).statusCode()).isEqualTo(200);
        assertThat(post("/api/v1/maintenance/requests", coord, "{\"title\":\"Broken tap\"}").statusCode()).isEqualTo(403);
        assertThat(post("/api/v1/maintenance/requests/" + UUID.randomUUID() + "/approve", coord, null).statusCode()).isEqualTo(403);

        assertThat(get("/api/v1/maintenance/requests", officeBoy).statusCode()).isEqualTo(200);
        assertThat(post("/api/v1/maintenance/requests", officeBoy, "{\"title\":\"Broken tap\"}").statusCode()).isEqualTo(201);
        assertThat(get("/api/v1/maintenance/requests", admin).statusCode()).isEqualTo(200);
        assertThat(post("/api/v1/maintenance/requests", admin, "{\"title\":\"Leaking pipe\"}").statusCode()).isEqualTo(201);
    }

    /** A driver is out of the maintenance queue, the departments and the suppliers; a poll he still reads and votes in. */
    @Test
    void aDriverIsOutOfMaintenanceDepartmentsAndSuppliersButStillVotesInAPoll() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        // a driver carries the employee role too: that is exactly the way in this test closes
        companyApi.addEmployee(company.id(),
                new AddEmployeeCommand("Driver", "driver@" + s + ".test", PASSWORD, null, Set.of(Role.DRIVER)));
        String admin = login("admin@" + s + ".test");
        String driver = login("driver@" + s + ".test");

        assertThat(get("/api/v1/maintenance/requests", driver).statusCode()).isEqualTo(403);
        assertThat(post("/api/v1/maintenance/requests", driver, "{\"title\":\"Broken tap\"}").statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/departments", driver).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/vendors", driver).statusCode()).isEqualTo(403);
        assertThat(get("/api/v1/office/provider/orders", driver).statusCode()).isEqualTo(403);

        // a poll: he reads it and he votes in it, and he does not put one to the company himself
        HttpResponse<String> vendor = post("/api/v1/vendors", admin,
                "{\"name\":\"Koshary House\",\"type\":\"RESTAURANT\"}");
        assertThat(vendor.statusCode()).as(vendor.body()).isEqualTo(201);
        UUID vendorId = UUID.fromString(first(vendor.body(), "\"id\":\"([0-9a-f-]{36})\""));
        String pollBody = "{\"vendorId\":\"" + vendorId + "\",\"title\":\"Where shall we eat?\","
                + "\"options\":[\"Koshary\",\"Falafel\"],\"closesAt\":\"" + OffsetDateTime.now().plusDays(1) + "\"}";

        assertThat(post("/api/v1/team-polls", driver, pollBody).statusCode()).isEqualTo(403);

        HttpResponse<String> poll = post("/api/v1/team-polls", admin, pollBody);
        assertThat(poll.statusCode()).as(poll.body()).isEqualTo(201);
        UUID pollId = UUID.fromString(first(poll.body(), "\"id\":\"([0-9a-f-]{36})\""));
        String optionId = first(poll.body(), "\"options\":\\[\\{\"id\":\"([0-9a-f-]{36})\"");

        assertThat(get("/api/v1/team-polls", driver).statusCode()).isEqualTo(200);
        assertThat(post("/api/v1/team-polls/" + pollId + "/vote", driver, "{\"optionId\":\"" + optionId + "\"}").statusCode())
                .isEqualTo(204);
    }

    /** The supplier is sent a request; he never reads the company's queue. */
    @Test
    void aVendorReadsOnlyTheRequestsHeWasOfferedNotTheCompanyQueue() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(company.id(),
                new AddEmployeeCommand("Vendor", "vendor@" + s + ".test", PASSWORD, null, Set.of(Role.VENDOR_MANAGER)));
        String admin = login("admin@" + s + ".test");
        String vendor = login("vendor@" + s + ".test");

        assertThat(post("/api/v1/maintenance/requests", admin, "{\"title\":\"Leaking pipe\"}").statusCode()).isEqualTo(201);
        HttpResponse<String> list = get("/api/v1/maintenance/requests", vendor);
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body().trim()).as("a vendor's queue is what was offered to him, and nothing was").isEqualTo("[]");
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

    private HttpResponse<String> get(String path, String token) throws Exception { return send(path, token, "GET", null); }

    private HttpResponse<String> post(String path, String token, String json) throws Exception { return send(path, token, "POST", json); }

    private HttpResponse<String> send(String path, String token, String method, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
