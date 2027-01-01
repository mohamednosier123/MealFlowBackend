package com.app.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.TestcontainersConfig;
import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.Role;
import com.app.ordering.OrderAction;
import com.app.ordering.OrderLineInput;
import com.app.ordering.OrderView;
import com.app.ordering.OrderingApi;
import com.app.ordering.PlaceOrderCommand;
import com.app.shared.Money;
import com.app.vendor.MenuItemView;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** The whole vendor settlement path over HTTP on a real PostgreSQL: preview, create, approve, pay (ledger), no double settling. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class VendorSettlementTests {

    private static final String PASSWORD = "password-12345";
    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"");

    @Value("${local.server.port}") int port;
    /** The company's own zone, the same setting the server reads: the test must not hard-code a city of its own. */
    @Value("${app.business-zone:Africa/Cairo}") String businessZone;
    @Autowired CompanyApi companyApi;
    @Autowired VendorApi vendorApi;
    @Autowired OrderingApi ordering;
    @Autowired JdbcTemplate db;
    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> call(String method, String path, String token, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aDeliveredOrderIsSettledOncePaidThroughTheLedgerAndCannotBeSettledAgain() throws Exception {
        String s = UUID.randomUUID().toString().substring(0, 8);
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co " + s, "Admin", "admin@" + s + ".test", PASSWORD));
        EmployeeView eve = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        EmployeeView manager = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Vera", "vera@" + s + ".test", PASSWORD, null, Set.of(Role.VENDOR_MANAGER)));
        VendorView vendor = vendorApi.createVendor(company.id(), "Cafe " + s, VendorType.RESTAURANT, null, Money.egp("20"));
        UUID cat = vendorApi.addCategory(company.id(), vendor.id(), "Breakfast").id();
        MenuItemView foul = vendorApi.addItem(company.id(), vendor.id(), cat, "Foul", null, Money.egp("40"));
        OrderView order = ordering.placeOrder(company.id(), eve.id(), new PlaceOrderCommand(vendor.id(), List.of(new OrderLineInput(foul.id(), 2)), null), null);
        for (OrderAction a : List.of(OrderAction.ACCEPT, OrderAction.PREPARE, OrderAction.MARK_READY, OrderAction.DELIVER)) {
            ordering.transition(company.id(), order.id(), a, manager.id());
        }

        HttpResponse<String> login = call("POST", "/api/v1/auth/login", null, "{\"email\":\"admin@" + s + ".test\",\"password\":\"" + PASSWORD + "\"}");
        Matcher m = TOKEN.matcher(login.body());
        assertThat(m.find()).as("login: " + login.body()).isTrue();
        String token = m.group(1);

        java.time.LocalDate today = LocalDate.now(java.time.ZoneId.of(businessZone));
        String period = "{\"vendorId\":\"" + vendor.id() + "\",\"from\":\"" + today.minusDays(1) + "\",\"to\":\"" + today + "\",\"commissionRate\":0.10}";
        HttpResponse<String> preview = call("POST", "/api/v1/settlements/vendors/preview", token, period);
        assertThat(preview.statusCode()).as(preview.body()).isEqualTo(200);
        assertThat(preview.body()).contains("\"gross\":100.00").contains("\"commission\":10.00").contains("\"net\":90.00").contains("\"orderCount\":1");   // 80 items + 20 delivery

        HttpResponse<String> created = call("POST", "/api/v1/settlements/vendors", token, period);
        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        Matcher id = ID.matcher(created.body());
        assertThat(id.find()).isTrue();
        String settlement = id.group(1);
        assertThat(created.body()).contains("\"status\":\"DRAFT\"");

        // the order is locked: another settlement for the same period has nothing left
        assertThat(call("POST", "/api/v1/settlements/vendors", token, period).statusCode()).isEqualTo(409);

        assertThat(call("POST", "/api/v1/settlements/vendors/" + settlement + "/pay", token, "{\"payoutReference\":\"TRX-1\"}").statusCode()).isEqualTo(409);   // not approved yet
        assertThat(call("POST", "/api/v1/settlements/vendors/" + settlement + "/approve", token, null).body()).contains("\"status\":\"APPROVED\"");
        HttpResponse<String> paid = call("POST", "/api/v1/settlements/vendors/" + settlement + "/pay", token, "{\"payoutReference\":\"TRX-1\"}");
        assertThat(paid.statusCode()).as(paid.body()).isEqualTo(200);
        assertThat(paid.body()).contains("\"status\":\"PAID\"").contains("TRX-1");

        Integer posted = db.queryForObject("select count(*) from ledger.ledger_transactions where tenant_id=? and idempotency_key like 'vendor-settlement:%'", Integer.class, company.id());
        assertThat(posted).isEqualTo(1);
        java.math.BigDecimal debit = db.queryForObject("select coalesce(sum(e.amount),0) from ledger.ledger_entries e join ledger.ledger_transactions t on t.id=e.transaction_id "
                + "where t.tenant_id=? and t.idempotency_key like 'vendor-settlement:%' and e.amount > 0", java.math.BigDecimal.class, company.id());
        assertThat(debit).isEqualByComparingTo("90.00");                     // the vendor is paid the net, the commission stays behind

        assertThat(call("POST", "/api/v1/settlements/vendors/" + settlement + "/void", token, "{\"reason\":\"x\"}").statusCode()).isEqualTo(409);   // a paid settlement cannot be voided
        assertThat(call("GET", "/api/v1/settlements/vendors/" + settlement + "/statement.csv", token, null).body()).contains("NET payable");
    }
}
