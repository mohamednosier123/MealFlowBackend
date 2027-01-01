package com.app.office;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.app.TestcontainersConfig;
import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.Role;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Office Services end to end over HTTP on a real PostgreSQL: ordering and stock, the employee tab and its ledger, partial payments, credit limits,
 * on-demand price approval, refunds, tenant isolation, provider scope, and concurrency.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"app.security.jwt.secret=test-secret-test-secret-test-secret-0123", "app.routing.provider=none"})
@Import(TestcontainersConfig.class)
class OfficeServicesTests {

    private static final String PASSWORD = "password-12345";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Value("${local.server.port}") int port;
    @Autowired CompanyApi companyApi;
    @Autowired JdbcTemplate db;
    private final HttpClient http = HttpClient.newHttpClient();

    record Res(int status, JsonNode body, String raw) {
        String id() { return body.path("id").asString(""); }
        String status_() { return body.path("status").asString(""); }
        BigDecimal num(String field) { return body.path(field).decimalValue(); }
    }

    private Res call(String method, String path, String token, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        HttpResponse<String> r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        JsonNode body;
        try { body = r.body() == null || r.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(r.body()); } catch (RuntimeException e) { body = JSON.createObjectNode(); }
        return new Res(r.statusCode(), body, r.body());
    }

    private String login(String email) throws Exception {
        Res r = call("POST", "/api/v1/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        assertThat(r.status()).as("login " + email + ": " + r.raw()).isEqualTo(200);
        return r.body().path("token").asString();
    }

    /** One company with an administrator, two employees, an office boy, a location tree, a few products and Office Services switched on. */
    class World {
        final String s = UUID.randomUUID().toString().substring(0, 8);
        UUID tenant;
        EmployeeView eve, ann, omar;
        String admin, eveT, annT, omarT;
        String building, floor, drinks, tea, water, coffee;

        World(Integer teaStock, BigDecimal creditLimit) throws Exception {
            CompanyView co = companyApi.registerCompany(new RegisterCompanyCommand("Co " + s, "Admin", "admin@" + s + ".test", PASSWORD));
            tenant = co.id();
            eve = companyApi.addEmployee(tenant, new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
            ann = companyApi.addEmployee(tenant, new AddEmployeeCommand("Ann", "ann@" + s + ".test", PASSWORD, null));
            omar = companyApi.addEmployee(tenant, new AddEmployeeCommand("Omar Office", "omar@" + s + ".test", PASSWORD, null, Set.of(Role.OFFICE_PROVIDER)));
            admin = login("admin@" + s + ".test");
            eveT = login("eve@" + s + ".test");
            annT = login("ann@" + s + ".test");
            omarT = login("omar@" + s + ".test");
            String limit = creditLimit == null ? "null" : creditLimit.toPlainString();
            assertThat(call("PUT", "/api/v1/office/admin/settings", admin, "{\"enabled\":true,\"payLaterEnabled\":true,\"payImmediatelyEnabled\":true,\"settlementPeriod\":\"WEEKLY\",\"weekStart\":\"SATURDAY\",\"defaultCreditLimit\":" + limit + "}").status()).isEqualTo(200);
            building = call("POST", "/api/v1/office/admin/locations", admin, "{\"name\":\"Building A\",\"kind\":\"BUILDING\"}").id();
            floor = call("POST", "/api/v1/office/admin/locations", admin, "{\"parentId\":\"" + building + "\",\"name\":\"Floor 2\",\"kind\":\"FLOOR\"}").id();
            drinks = call("POST", "/api/v1/office/admin/categories", admin, "{\"name\":\"Drinks\"}").id();
            tea = call("POST", "/api/v1/office/manage/products", admin, "{\"categoryId\":\"" + drinks + "\",\"name\":\"Tea\",\"price\":10,\"stockQty\":" + teaStock + ",\"minStock\":1}").id();
            water = call("POST", "/api/v1/office/manage/products", admin, "{\"categoryId\":\"" + drinks + "\",\"name\":\"Water\",\"price\":8,\"stockQty\":100}").id();
            coffee = call("POST", "/api/v1/office/manage/products", admin, "{\"categoryId\":\"" + drinks + "\",\"name\":\"Coffee\",\"price\":20,\"madeToOrder\":true}").id();
            assertThat(call("PUT", "/api/v1/office/admin/providers/" + omar.id(), admin, "{\"active\":true,\"locationIds\":[]}").status()).isEqualTo(200);
        }

        Res order(String token, String location, String method, String key, String... itemsAndQty) throws Exception {
            StringBuilder items = new StringBuilder();
            for (int i = 0; i < itemsAndQty.length; i += 2) items.append(i == 0 ? "" : ",").append("{\"productId\":\"").append(itemsAndQty[i]).append("\",\"quantity\":").append(itemsAndQty[i + 1]).append("}");
            return call("POST", "/api/v1/office/orders", token, "{\"items\":[" + items + "],\"locationId\":\"" + location + "\",\"paymentMethod\":\"" + method + "\"" + (key == null ? "" : ",\"idempotencyKey\":\"" + key + "\"") + "}");
        }

        /** accept -> prepare -> ready -> dispatch -> deliver, as the office boy */
        Res deliver(String orderId) throws Exception {
            for (String step : List.of("accept", "prepare", "ready", "dispatch")) assertThat(call("POST", "/api/v1/office/provider/orders/" + orderId + "/" + step, omarT, null).status()).as(step).isEqualTo(200);
            return call("POST", "/api/v1/office/provider/orders/" + orderId + "/deliver", omarT, null);
        }

        BigDecimal balance(String token) throws Exception { return call("GET", "/api/v1/office/account", token, null).num("balance"); }

        int stock(String product) { return db.queryForObject("select stock_qty from office.products where id=?::uuid", Integer.class, product); }
    }

    @Test
    void anOrderOnTheTabIsChargedOnceWhenDeliveredAndStockGoesDownOnce() throws Exception {
        World w = new World(5, null);
        Res placed = w.order(w.eveT, w.floor, "TAB", "k-" + w.s, w.tea, "2", w.water, "1");
        assertThat(placed.status()).as(placed.raw()).isEqualTo(201);
        assertThat(placed.num("total")).isEqualByComparingTo("28");          // 2 x 10 + 8, from the catalogue price
        assertThat(w.stock(w.tea)).isEqualTo(3);

        // the same request again gives the same order back and takes no more stock
        Res again = w.order(w.eveT, w.floor, "TAB", "k-" + w.s, w.tea, "2", w.water, "1");
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.id()).isEqualTo(placed.id());
        assertThat(w.stock(w.tea)).isEqualTo(3);

        assertThat(w.balance(w.eveT)).isEqualByComparingTo("0");              // nothing is owed until it is delivered
        Res delivered = w.deliver(placed.id());
        assertThat(delivered.status_()).isEqualTo("DELIVERED");
        assertThat(w.balance(w.eveT)).isEqualByComparingTo("28");
        assertThat(call("POST", "/api/v1/office/provider/orders/" + placed.id() + "/deliver", w.omarT, null).status()).isEqualTo(409);   // cannot be delivered (or charged) twice
        assertThat(db.queryForObject("select count(*) from office.ledger_entries where tenant_id=? and kind='CHARGE'", Integer.class, w.tenant)).isEqualTo(1);
    }

    @Test
    void aCashOrderIsOwedToTheOfficeBoyAndNotToTheSalaryTab() throws Exception {
        World w = new World(5, null);
        Res placed = w.order(w.eveT, w.floor, "IMMEDIATE", null, w.water, "2");
        assertThat(w.deliver(placed.id()).status_()).isEqualTo("DELIVERED");
        Res account = call("GET", "/api/v1/office/account", w.eveT, null);
        assertThat(account.num("balance")).isEqualByComparingTo("0");
        assertThat(account.num("totalPurchases")).isEqualByComparingTo("0");   // cash never touches the salary tab
        Res credit = call("GET", "/api/v1/office/credit/me", w.eveT, null);
        assertThat(credit.num("outstanding")).isEqualByComparingTo("16");       // due until the office boy has it
    }

    @Test
    void stockCannotBeOversoldAndACancelledOrderGivesTheStockBackAndOwesNothing() throws Exception {
        World w = new World(3, null);
        Res tooMany = w.order(w.eveT, w.floor, "TAB", null, w.tea, "4");
        assertThat(tooMany.status()).isEqualTo(409);
        assertThat(tooMany.raw()).contains("OUT_OF_STOCK");
        assertThat(w.stock(w.tea)).isEqualTo(3);

        Res placed = w.order(w.eveT, w.floor, "TAB", null, w.tea, "3");
        assertThat(placed.status()).isEqualTo(201);
        assertThat(w.stock(w.tea)).isZero();
        assertThat(call("POST", "/api/v1/office/orders/" + placed.id() + "/cancel", w.eveT, "{\"reason\":\"changed my mind\"}").status_()).isEqualTo("CANCELLED");
        assertThat(w.stock(w.tea)).isEqualTo(3);
        assertThat(w.balance(w.eveT)).isEqualByComparingTo("0");
        assertThat(db.queryForObject("select count(*) from office.ledger_entries where tenant_id=?", Integer.class, w.tenant)).isZero();
        // a made-to-order product is never limited by stock
        assertThat(w.order(w.eveT, w.floor, "TAB", null, w.coffee, "50").status()).isEqualTo(201);
    }

    @Test
    void theOrderStatesCannotBeSkippedOrChangedByTheWrongPerson() throws Exception {
        World w = new World(5, null);
        Res placed = w.order(w.eveT, w.floor, "TAB", null, w.water, "1");
        assertThat(call("POST", "/api/v1/office/provider/orders/" + placed.id() + "/deliver", w.omarT, null).status()).isEqualTo(409);   // PENDING -> DELIVERED is not allowed
        assertThat(call("POST", "/api/v1/office/provider/orders/" + placed.id() + "/accept", w.eveT, null).status()).isEqualTo(403);      // an employee is not office staff
        assertThat(call("POST", "/api/v1/office/provider/orders/" + placed.id() + "/accept", w.omarT, null).status_()).isEqualTo("ACCEPTED");
        assertThat(call("POST", "/api/v1/office/provider/orders/" + placed.id() + "/prepare", w.omarT, null).status_()).isEqualTo("PREPARING");
        assertThat(call("POST", "/api/v1/office/orders/" + placed.id() + "/cancel", w.eveT, null).status()).isEqualTo(409);               // too late for the employee to cancel
    }

    @Test
    void theCreditLimitStopsTabOrdersButNotPaymentOnDelivery() throws Exception {
        World w = new World(50, new BigDecimal("50"));
        assertThat(w.order(w.eveT, w.floor, "TAB", null, w.tea, "3").status()).isEqualTo(201);        // 30 of 50
        Res over = w.order(w.eveT, w.floor, "TAB", null, w.tea, "3");                                  // 30 + 30 > 50, even before the first is delivered
        assertThat(over.status()).isEqualTo(409);
        assertThat(over.raw()).contains("CREDIT_LIMIT_EXCEEDED");
        assertThat(w.order(w.eveT, w.floor, "IMMEDIATE", null, w.tea, "3").status()).isEqualTo(201);
        // an administrator can give one person a higher limit
        assertThat(call("PUT", "/api/v1/office/admin/accounts/" + w.eve.id() + "/credit-limit", w.admin, "{\"creditLimit\":500}").status()).isEqualTo(200);
        assertThat(w.order(w.eveT, w.floor, "TAB", null, w.tea, "3").status()).isEqualTo(201);
        assertThat(call("PUT", "/api/v1/office/admin/accounts/" + w.eve.id() + "/credit-limit", w.eveT, "{\"creditLimit\":999}").status()).isEqualTo(403);
    }

    @Test
    void paymentsAreSpreadOverTheOldestDebtFirstPartialPaymentsWorkAndRetriesAreHarmless() throws Exception {
        World w = new World(50, null);
        String first = w.order(w.eveT, w.floor, "TAB", null, w.tea, "2", w.water, "1").id();          // 28
        w.deliver(first);
        String second = w.order(w.eveT, w.floor, "TAB", null, w.tea, "2").id();                        // 20
        w.deliver(second);
        assertThat(w.balance(w.eveT)).isEqualByComparingTo("48");

        Res paid = call("POST", "/api/v1/office/accounts/" + w.eve.id() + "/payments", w.omarT, "{\"amount\":30,\"method\":\"CASH\",\"idempotencyKey\":\"p1\"}");
        assertThat(paid.status()).as(paid.raw()).isEqualTo(200);
        assertThat(paid.num("balanceAfter")).isEqualByComparingTo("18");
        // 28 went to the first order, 2 to the second
        List<BigDecimal> parts = db.queryForList("select a.amount from office.payment_allocations a join office.ledger_entries e on e.id=a.charge_entry_id where a.tenant_id=? order by e.created_at, a.amount desc", BigDecimal.class, w.tenant);
        assertThat(parts).hasSize(2);
        assertThat(parts.get(0)).isEqualByComparingTo("28");
        assertThat(parts.get(1)).isEqualByComparingTo("2");

        Res retry = call("POST", "/api/v1/office/accounts/" + w.eve.id() + "/payments", w.omarT, "{\"amount\":30,\"method\":\"CASH\",\"idempotencyKey\":\"p1\"}");
        assertThat(retry.body().path("replay").asBoolean()).isTrue();
        assertThat(w.balance(w.eveT)).isEqualByComparingTo("18");                                      // not 6
        assertThat(call("POST", "/api/v1/office/accounts/" + w.eve.id() + "/payments", w.omarT, "{\"amount\":19,\"method\":\"CASH\",\"idempotencyKey\":\"p2\"}").status()).isEqualTo(409);   // more than owed
        assertThat(call("POST", "/api/v1/office/accounts/" + w.eve.id() + "/payments", w.omarT, "{\"amount\":18,\"method\":\"TRANSFER\",\"reference\":\"bank-1\",\"idempotencyKey\":\"p3\"}").status()).isEqualTo(200);
        assertThat(w.balance(w.eveT)).isEqualByComparingTo("0");

        // an employee cannot record a payment for themselves, and cannot look at somebody else's tab
        assertThat(call("POST", "/api/v1/office/accounts/" + w.eve.id() + "/payments", w.eveT, "{\"amount\":1,\"method\":\"CASH\",\"idempotencyKey\":\"self\"}").status()).isEqualTo(403);
        assertThat(call("GET", "/api/v1/office/accounts/" + w.eve.id(), w.annT, null).status()).isEqualTo(403);

        Res statement = call("GET", "/api/v1/office/account/statements?period=WEEKLY&date=" + LocalDate.now(), w.eveT, null);
        assertThat(statement.status()).isEqualTo(200);
        assertThat(statement.num("charges")).isEqualByComparingTo("48");
        assertThat(statement.num("payments")).isEqualByComparingTo("48");
        assertThat(statement.num("closingBalance")).isEqualByComparingTo("0");
    }

    @Test
    void refundsAreSeparateEntriesTheLedgerCannotBeEditedAndOnlyAdminsCanRefund() throws Exception {
        World w = new World(50, null);
        String id = w.order(w.eveT, w.floor, "TAB", null, w.tea, "2", w.water, "1").id();
        w.deliver(id);
        assertThat(call("POST", "/api/v1/office/admin/orders/" + id + "/refund", w.omarT, "{\"amount\":10,\"reason\":\"x\",\"idempotencyKey\":\"r0\"}").status()).isEqualTo(403);
        Res refund = call("POST", "/api/v1/office/admin/orders/" + id + "/refund", w.admin, "{\"amount\":10,\"reason\":\"one tea was warm\",\"idempotencyKey\":\"r1\"}");
        assertThat(refund.status()).as(refund.raw()).isEqualTo(200);
        assertThat(refund.num("balanceAfter")).isEqualByComparingTo("18");
        assertThat(call("POST", "/api/v1/office/admin/orders/" + id + "/refund", w.admin, "{\"amount\":10,\"reason\":\"one tea was warm\",\"idempotencyKey\":\"r1\"}").num("balanceAfter")).isEqualByComparingTo("18");   // retry
        assertThat(call("POST", "/api/v1/office/admin/orders/" + id + "/refund", w.admin, "{\"amount\":19,\"reason\":\"too much\",\"idempotencyKey\":\"r2\"}").status()).isEqualTo(409);   // only 18 is left to refund
        assertThat(db.queryForObject("select count(*) from office.ledger_entries where tenant_id=?", Integer.class, w.tenant)).isEqualTo(2);   // the charge and the refund
        assertThatThrownBy(() -> db.update("update office.ledger_entries set memo='edited' where tenant_id=?", w.tenant)).hasMessageContaining("append-only");
        assertThatThrownBy(() -> db.update("delete from office.ledger_entries where tenant_id=?", w.tenant)).hasMessageContaining("append-only");
    }

    @Test
    void anOnDemandProductIsOnlyChargedAtThePriceTheEmployeeApproved() throws Exception {
        World w = new World(5, null);
        Res request = call("POST", "/api/v1/office/requests", w.eveT, "{\"name\":\"Green tea\",\"description\":\"the Lipton box\",\"quantity\":1,\"locationId\":\"" + w.floor + "\",\"paymentMethod\":\"TAB\",\"idempotencyKey\":\"r-" + w.s + "\"}");
        assertThat(request.status()).as(request.raw()).isEqualTo(201);
        String id = request.id();
        assertThat(call("POST", "/api/v1/office/requests", w.eveT, "{\"name\":\"Green tea\",\"quantity\":1,\"locationId\":\"" + w.floor + "\",\"paymentMethod\":\"TAB\",\"idempotencyKey\":\"r-" + w.s + "\"}").id()).isEqualTo(id);   // retry

        // nothing can be bought or delivered before a price is approved
        assertThat(call("POST", "/api/v1/office/provider/requests/" + id + "/purchase", w.omarT, null).status()).isEqualTo(409);
        Res quote1 = call("POST", "/api/v1/office/provider/requests/" + id + "/quotation", w.omarT, "{\"total\":40,\"note\":\"from the shop downstairs\"}");
        assertThat(quote1.status()).as(quote1.raw()).isEqualTo(200);
        assertThat(quote1.status_()).isEqualTo("PRICE_PROPOSED");
        String q1 = quote1.body().path("quotations").path(0).path("id").asString();
        assertThat(call("POST", "/api/v1/office/provider/requests/" + id + "/purchase", w.omarT, null).status()).isEqualTo(409);
        assertThat(call("POST", "/api/v1/office/requests/" + id + "/approve-price", w.omarT, "{\"quotationId\":\"" + q1 + "\"}").status()).isIn(403, 404, 409);   // the office boy cannot approve his own price
        assertThat(call("POST", "/api/v1/office/requests/" + id + "/approve-price", w.eveT, "{\"quotationId\":\"" + UUID.randomUUID() + "\"}").status()).isEqualTo(409);   // not the quotation on the table
        assertThat(call("POST", "/api/v1/office/requests/" + id + "/approve-price", w.annT, "{\"quotationId\":\"" + q1 + "\"}").status()).isEqualTo(404);                // someone else's request

        Res approved = call("POST", "/api/v1/office/requests/" + id + "/approve-price", w.eveT, "{\"quotationId\":\"" + q1 + "\"}");
        assertThat(approved.status_()).as(approved.raw()).isEqualTo("APPROVED");
        assertThat(call("POST", "/api/v1/office/provider/requests/" + id + "/purchase", w.omarT, null).status_()).isEqualTo("PURCHASING");

        // the shop charged more: the request goes back to the employee, and nothing is owed yet
        Res changed = call("POST", "/api/v1/office/provider/requests/" + id + "/ready", w.omarT, "{\"finalTotal\":55}");
        assertThat(changed.status_()).isEqualTo("PRICE_PROPOSED");
        assertThat(call("POST", "/api/v1/office/provider/requests/" + id + "/deliver", w.omarT, null).status()).isEqualTo(409);
        assertThat(w.balance(w.eveT)).isEqualByComparingTo("0");
        String q2 = changed.body().path("quotations").path(changed.body().path("quotations").size() - 1).path("id").asString();
        assertThat(call("POST", "/api/v1/office/requests/" + id + "/approve-price", w.eveT, "{\"quotationId\":\"" + q1 + "\"}").status()).isEqualTo(409);   // the old price is no longer valid
        assertThat(call("POST", "/api/v1/office/requests/" + id + "/approve-price", w.eveT, "{\"quotationId\":\"" + q2 + "\"}").status_()).isEqualTo("APPROVED");
        assertThat(call("POST", "/api/v1/office/provider/requests/" + id + "/purchase", w.omarT, null).status_()).isEqualTo("PURCHASING");
        assertThat(call("POST", "/api/v1/office/provider/requests/" + id + "/ready", w.omarT, "{\"finalTotal\":55}").status_()).isEqualTo("READY");
        assertThat(call("POST", "/api/v1/office/provider/requests/" + id + "/deliver", w.omarT, null).status_()).isEqualTo("DELIVERED");
        assertThat(w.balance(w.eveT)).isEqualByComparingTo("55");            // the approved price, not 40
        assertThat(call("POST", "/api/v1/office/provider/requests/" + id + "/deliver", w.omarT, null).status()).isEqualTo(409);
        assertThat(db.queryForObject("select count(*) from office.ledger_entries where tenant_id=?", Integer.class, w.tenant)).isEqualTo(1);
    }

    @Test
    void anEmployeeCanDeclineAPriceAndTheOfficeBoyCanSayItIsUnavailable() throws Exception {
        World w = new World(5, null);
        String id = call("POST", "/api/v1/office/requests", w.eveT, "{\"name\":\"Oat milk\",\"quantity\":2,\"locationId\":\"" + w.floor + "\",\"paymentMethod\":\"IMMEDIATE\"}").id();
        call("POST", "/api/v1/office/provider/requests/" + id + "/quotation", w.omarT, "{\"total\":90}");
        Res declined = call("POST", "/api/v1/office/requests/" + id + "/decline-price", w.eveT, "{\"reason\":\"too expensive\"}");
        assertThat(declined.status_()).isEqualTo("UNDER_REVIEW");
        Res unavailable = call("POST", "/api/v1/office/provider/requests/" + id + "/unavailable", w.omarT, "{\"reason\":\"not sold nearby\",\"alternative\":\"regular milk\"}");
        assertThat(unavailable.status_()).isEqualTo("UNAVAILABLE");
        assertThat(unavailable.body().path("alternative").asString()).isEqualTo("regular milk");
        assertThat(w.balance(w.eveT)).isEqualByComparingTo("0");
    }

    @Test
    void companiesAndEmployeesCannotSeeEachOthersOrdersAndOfficeBoysOnlySeeTheirOwnLocations() throws Exception {
        World a = new World(10, null);
        World b = new World(10, null);
        String orderA = a.order(a.eveT, a.floor, "TAB", null, a.water, "1").id();

        // another company: nothing of company A is visible or changeable, with company B's own credentials
        assertThat(call("GET", "/api/v1/office/orders/" + orderA, b.eveT, null).status()).isEqualTo(404);
        assertThat(call("POST", "/api/v1/office/provider/orders/" + orderA + "/accept", b.omarT, null).status()).isEqualTo(404);
        assertThat(call("GET", "/api/v1/office/provider/orders", b.omarT, null).raw()).doesNotContain(orderA);
        assertThat(call("GET", "/api/v1/office/admin/reports", b.admin, null).raw()).doesNotContain("Co " + a.s);
        assertThat(a.order(b.eveT, a.floor, "TAB", null, a.water, "1").status()).isIn(400, 404, 409);           // company A's location and product mean nothing to company B

        // another employee of the same company
        assertThat(call("GET", "/api/v1/office/orders/" + orderA, a.annT, null).status()).isEqualTo(404);
        assertThat(call("POST", "/api/v1/office/orders/" + orderA + "/cancel", a.annT, null).status()).isEqualTo(404);

        // an office boy limited to Floor 2 does not see an order placed for Building A's reception, but sees one for Floor 2
        assertThat(call("PUT", "/api/v1/office/admin/providers/" + a.omar.id(), a.admin, "{\"active\":true,\"locationIds\":[\"" + a.floor + "\"]}").status()).isEqualTo(200);
        String reception = a.order(a.eveT, a.building, "TAB", null, a.water, "1").id();
        assertThat(call("GET", "/api/v1/office/provider/orders", a.omarT, null).raw()).contains(orderA).doesNotContain(reception);
        assertThat(call("POST", "/api/v1/office/provider/orders/" + reception + "/accept", a.omarT, null).status()).isEqualTo(404);
        assertThat(call("POST", "/api/v1/office/provider/orders/" + orderA + "/accept", a.omarT, null).status_()).isEqualTo("ACCEPTED");
    }

    @Test
    void officeServicesStayOffUntilTheCompanyTurnsThemOnAndPaymentOptionsAreHonoured() throws Exception {
        String s = UUID.randomUUID().toString().substring(0, 8);
        CompanyView co = companyApi.registerCompany(new RegisterCompanyCommand("Off " + s, "Admin", "admin@" + s + ".test", PASSWORD));
        companyApi.addEmployee(co.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        String eve = login("eve@" + s + ".test"), admin = login("admin@" + s + ".test");
        assertThat(call("GET", "/api/v1/office/products", eve, null).status()).isEqualTo(409);
        assertThat(call("GET", "/api/v1/office/settings", eve, null).body().path("enabled").asBoolean()).isFalse();
        assertThat(call("PUT", "/api/v1/office/admin/settings", eve, "{\"enabled\":true,\"payLaterEnabled\":true,\"payImmediatelyEnabled\":true,\"settlementPeriod\":\"WEEKLY\"}").status()).isEqualTo(403);

        World w = new World(5, null);
        assertThat(call("PUT", "/api/v1/office/admin/settings", w.admin, "{\"enabled\":true,\"payLaterEnabled\":false,\"payImmediatelyEnabled\":true,\"settlementPeriod\":\"MONTHLY\"}").status()).isEqualTo(200);
        Res tab = w.order(w.eveT, w.floor, "TAB", null, w.water, "1");
        assertThat(tab.status()).isEqualTo(400);
        assertThat(tab.raw()).contains("PAYMENT_METHOD_NOT_ALLOWED");
        assertThat(w.order(w.eveT, w.floor, "IMMEDIATE", null, w.water, "1").status()).isEqualTo(201);
        assertThat(call("GET", "/api/v1/office/account", w.eveT, null).body().path("settlementPeriod").asString()).isEqualTo("MONTHLY");
    }

    @Test
    void theOfficeBoyManagesPricesAndStockAndEveryPriceChangeIsAudited() throws Exception {
        World w = new World(5, null);
        Res changed = call("PATCH", "/api/v1/office/manage/products/" + w.tea, w.omarT, "{\"price\":12}");
        assertThat(changed.status()).as(changed.raw()).isEqualTo(200);
        assertThat(call("POST", "/api/v1/office/manage/products/" + w.tea + "/stock", w.omarT, "{\"delta\":10,\"reason\":\"RESTOCK\"}").body().path("stockQty").asInt()).isEqualTo(15);
        assertThat(call("POST", "/api/v1/office/manage/products/" + w.tea + "/stock", w.omarT, "{\"delta\":-100,\"reason\":\"ADJUSTMENT\"}").status()).isEqualTo(409);
        assertThat(call("PATCH", "/api/v1/office/manage/products/" + w.tea, w.eveT, "{\"price\":1}").status()).isEqualTo(403);
        assertThat(db.queryForObject("select count(*) from audit_log where tenant_id=? and action='OFFICE_PRICE_CHANGED'", Integer.class, w.tenant)).isEqualTo(1);
        assertThat(w.order(w.eveT, w.floor, "IMMEDIATE", null, w.tea, "1").num("total")).isEqualByComparingTo("12");
        // dropping to the minimum raises a low-stock event for the office boy (stock 15 -> 1 with a minimum of 1)
        assertThat(w.order(w.eveT, w.floor, "IMMEDIATE", null, w.tea, "13").status()).isEqualTo(201);
        assertThat(call("GET", "/api/v1/office/manage/inventory", w.omarT, null).raw()).contains("\"lowStock\":true");
    }

    @Test
    void tenOrdersForTheLastFiveUnitsSellExactlyFiveAndTwoPaymentsAtOnceNeverOverpay() throws Exception {
        World w = new World(5, null);
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Callable<Integer>> buyers = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                int n = i;
                buyers.add(() -> w.order(n % 2 == 0 ? w.eveT : w.annT, w.floor, "IMMEDIATE", "c-" + w.s + "-" + n, w.tea, "1").status());
            }
            int created = 0, refused = 0;
            for (Future<Integer> f : pool.invokeAll(buyers)) {
                int status = f.get();
                if (status == 201) created++; else if (status == 409) refused++;
            }
            assertThat(created).isEqualTo(5);
            assertThat(refused).isEqualTo(5);
            assertThat(w.stock(w.tea)).isZero();

            // two collections of the full amount at the same moment: one wins, the other is refused, and the tab never goes negative
            String id = w.order(w.eveT, w.floor, "TAB", null, w.water, "5").id();   // 40
            w.deliver(id);
            List<Callable<Integer>> payers = List.of(
                    () -> call("POST", "/api/v1/office/accounts/" + w.eve.id() + "/payments", w.omarT, "{\"amount\":40,\"method\":\"CASH\",\"idempotencyKey\":\"a-" + w.s + "\"}").status(),
                    () -> call("POST", "/api/v1/office/accounts/" + w.eve.id() + "/payments", w.admin, "{\"amount\":40,\"method\":\"CASH\",\"idempotencyKey\":\"b-" + w.s + "\"}").status());
            List<Integer> results = new ArrayList<>();
            for (Future<Integer> f : pool.invokeAll(payers)) results.add(f.get());
            assertThat(results).containsExactlyInAnyOrder(200, 409);
            assertThat(w.balance(w.eveT)).isEqualByComparingTo("0");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void aSpecialRequestPaidInCashCanBeHandedOverAndItsMoneyConfirmedOnce() throws Exception {
        World w = new World(5, null);
        for (String method : List.of("CASH", "CASH_IN_A_WEEK")) {
            String id = call("POST", "/api/v1/office/requests", w.eveT, "{\"name\":\"Desk lamp\",\"quantity\":1,\"locationId\":\"" + w.floor + "\",\"paymentMethod\":\"" + method + "\"}").id();
            Res quoted = call("POST", "/api/v1/office/provider/requests/" + id + "/quotation", w.omarT, "{\"total\":90}");
            String q = quoted.body().path("quotations").path(0).path("id").asString();
            call("POST", "/api/v1/office/requests/" + id + "/approve-price", w.eveT, "{\"quotationId\":\"" + q + "\"}");
            call("POST", "/api/v1/office/provider/requests/" + id + "/purchase", w.omarT, null);
            call("POST", "/api/v1/office/provider/requests/" + id + "/ready", w.omarT, "{\"finalTotal\":90}");
            Res delivered = call("POST", "/api/v1/office/provider/requests/" + id + "/deliver", w.omarT, null);
            assertThat(delivered.status()).as(method + ": " + delivered.raw()).isEqualTo(200);
        }
        Res credit = call("GET", "/api/v1/office/credit/me", w.eveT, null);
        assertThat(credit.num("outstanding")).isEqualByComparingTo("180");
        String row = credit.body().path("rows").path(0).path("id").asString();
        assertThat(call("POST", "/api/v1/office/provider/credit/" + row + "/paid", w.omarT, null).status()).isEqualTo(200);
        assertThat(call("POST", "/api/v1/office/provider/credit/" + row + "/paid", w.omarT, null).status()).isEqualTo(409);
        assertThat(call("GET", "/api/v1/office/credit/me", w.eveT, null).num("outstanding")).isEqualByComparingTo("90");
    }

    @Test
    void theSettlementOverviewAndReportsShowWhatWasSoldAndWhoOwes() throws Exception {
        World w = new World(50, null);
        w.deliver(w.order(w.eveT, w.floor, "TAB", null, w.tea, "2").id());
        w.deliver(w.order(w.annT, w.floor, "TAB", null, w.water, "1", w.tea, "1").id());
        call("POST", "/api/v1/office/accounts/" + w.eve.id() + "/payments", w.omarT, "{\"amount\":5,\"method\":\"CASH\",\"idempotencyKey\":\"s1\"}");
        Res settlement = call("GET", "/api/v1/office/admin/settlements?period=WEEKLY&date=" + LocalDate.now(), w.admin, null);
        assertThat(settlement.status()).as(settlement.raw()).isEqualTo(200);
        assertThat(settlement.num("totalCharged")).isEqualByComparingTo("38");
        assertThat(settlement.num("totalPaid")).isEqualByComparingTo("5");
        assertThat(settlement.num("totalOutstanding")).isEqualByComparingTo("33");
        assertThat(call("GET", "/api/v1/office/admin/settlements", w.eveT, null).status()).isEqualTo(403);

        Res report = call("GET", "/api/v1/office/admin/reports", w.admin, null);
        assertThat(report.status()).as(report.raw()).isEqualTo(200);
        assertThat(report.body().path("topProducts").path(0).path("product").asString()).isEqualTo("Tea");
        assertThat(report.body().path("outstandingBalances").size()).isEqualTo(2);
        assertThat(report.body().path("providers").path(0).path("completed").asInt()).isEqualTo(2);
        Res sales = call("GET", "/api/v1/office/provider/my-sales", w.omarT, null);
        assertThat(sales.num("totalSales")).isEqualByComparingTo("38");
        assertThat(call("GET", "/api/v1/office/provider/accounts", w.omarT, null).body().size()).isEqualTo(2);
    }
}
