package com.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.costallocation.AllocationRequest;
import com.app.costallocation.AllocationResult;
import com.app.costallocation.AllocationRule;
import com.app.costallocation.CostAllocationApi;
import com.app.costallocation.Participant;
import com.app.costallocation.SharedAmount;
import com.app.ledger.LedgerApi;
import com.app.ledger.PostedTransaction;
import com.app.shared.Money;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Real PostgreSQL: immutable balanced postings, idempotent replay, wallet and allowance endpoints, tenant isolation. */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class LedgerApiTests {

    private static final String PASSWORD = "password-12345";
    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");

    @Value("${local.server.port}") int port;
    @Autowired CompanyApi companyApi;
    @Autowired LedgerApi ledger;
    @Autowired CostAllocationApi allocation;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void chargeIsPostedOnceWalletReflectsItAndAllowanceIsTracked() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        EmployeeView eve = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));

        AllocationResult result = allocation.allocate(new AllocationRequest(Money.EGP,
                List.of(new Participant(eve.id(), Money.egp("100"), 1)), null, null, null,
                SharedAmount.of(Money.egp("30"), AllocationRule.EQUAL)));
        UUID order = UUID.randomUUID();
        String key = "order-" + order;

        PostedTransaction first = ledger.postOrderCharge(company.id(), order, result, false, null, key);
        PostedTransaction again = ledger.postOrderCharge(company.id(), order, result, false, null, key);
        assertThat(first.replayed()).isFalse();
        assertThat(again.replayed()).isTrue();
        assertThat(again.transactionId()).isEqualTo(first.transactionId());

        String admin = login("admin@" + s + ".test");
        assertThat(put("/api/v1/allowances/company", admin, "{\"monthlyAmount\":50}").statusCode()).isEqualTo(200);

        HttpResponse<String> wallet = get("/api/v1/me/wallet", login("eve@" + s + ".test"));
        assertThat(wallet.statusCode()).isEqualTo(200);
        assertThat(wallet.body())
                .contains("\"outstanding\":{\"amount\":\"70.00\"")          // charged once, not twice
                .contains("\"companyContributions\":{\"amount\":\"30.00\"")
                .contains("\"remainingMonthlyAllowance\":{\"amount\":\"20.00\"");   // 50 - 30 used
    }

    @Test
    void aReversalCanOnlyHappenOnceAndRestoresTheBalance() {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        EmployeeView eve = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        AllocationResult result = allocation.allocate(new AllocationRequest(Money.EGP,
                List.of(new Participant(eve.id(), Money.egp("100"), 1)), null, null, null, null));
        PostedTransaction charge = ledger.postOrderCharge(company.id(), UUID.randomUUID(), result, false, null, "c-" + s);

        ledger.reverse(company.id(), charge.transactionId(), com.app.ledger.TransactionType.CANCELLATION_ADJUSTMENT, null, "r1-" + s);
        var wallet = ledger.wallet(company.id(), eve.id(), java.time.ZonedDateTime.now());
        assertThat(wallet.outstanding()).isEqualTo(Money.egp("0"));
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> ledger.reverse(company.id(), charge.transactionId(), com.app.ledger.TransactionType.CANCELLATION_ADJUSTMENT, null, "r2-" + s));
    }

    @Test
    void anAdminCannotReadOrConfigureAnEmployeeOfAnotherCompany() throws Exception {
        String a = uniq(), b = uniq();
        companyApi.registerCompany(new RegisterCompanyCommand("A", "Admin A", "admin@" + a + ".test", PASSWORD));
        CompanyView companyB = companyApi.registerCompany(new RegisterCompanyCommand("B", "Admin B", "admin@" + b + ".test", PASSWORD));
        EmployeeView bob = companyApi.addEmployee(companyB.id(), new AddEmployeeCommand("Bob", "bob@" + b + ".test", PASSWORD, null));

        String adminA = login("admin@" + a + ".test");
        assertThat(get("/api/v1/employees/" + bob.id() + "/wallet", adminA).statusCode()).isEqualTo(404);
        assertThat(put("/api/v1/allowances/employees/" + bob.id(), adminA, "{\"monthlyAmount\":1}").statusCode()).isEqualTo(404);
    }

    @Test
    void ordinaryEmployeesCannotSetAllowances() throws Exception {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        assertThat(put("/api/v1/allowances/company", login("eve@" + s + ".test"), "{\"monthlyAmount\":1}").statusCode()).isEqualTo(403);
    }

    private static String uniq() { return UUID.randomUUID().toString().substring(0, 8); }

    private String login(String email) throws Exception {
        HttpResponse<String> r = send("/api/v1/auth/login", null, "POST", "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        Matcher m = TOKEN.matcher(r.body());
        assertThat(m.find()).as("login status=" + r.statusCode() + " body=" + r.body()).isTrue();
        return m.group(1);
    }

    private HttpResponse<String> get(String path, String token) throws Exception { return send(path, token, "GET", null); }

    private HttpResponse<String> put(String path, String token, String json) throws Exception { return send(path, token, "PUT", json); }

    private HttpResponse<String> send(String path, String token, String method, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
