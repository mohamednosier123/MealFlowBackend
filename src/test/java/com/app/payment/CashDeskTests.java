package com.app.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.TestcontainersConfig;
import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.Role;
import com.app.ledger.LedgerApi;
import com.app.pricing.PolicyScope;
import com.app.pricing.PricingApi;
import com.app.pricing.SubsidyKind;
import com.app.pricing.SubsidyPolicy;
import com.app.shared.Money;
import com.app.vendor.MenuItemView;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.math.BigDecimal;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import com.app.ordering.*;
import com.app.vendor.*;
import java.net.URI;
import java.net.http.*;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;

/** Cash is confirmed by whoever takes it, booked once, and given back only when it was really taken. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class CashDeskTests {

    private static final String PASSWORD = "password-12345";

    @Value("${local.server.port}") int port;
    @Autowired CompanyApi companyApi;
    @Autowired VendorApi vendorApi;
    @Autowired PricingApi pricingApi;
    @Autowired LedgerApi ledger;
    @Autowired OrderingApi ordering;
    private final HttpClient http = HttpClient.newHttpClient();

    private record Fixture(CompanyView company, EmployeeView eve, EmployeeView manager, VendorView vendor, MenuItemView foul, MenuItemView tea) {}

    private Fixture fixture() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co " + s, "Admin", "admin@" + s + ".test", PASSWORD));
        EmployeeView eve = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        EmployeeView manager = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Vera", "vera@" + s + ".test", PASSWORD, null, Set.of(Role.VENDOR_MANAGER)));
        VendorView vendor = vendorApi.createVendor(company.id(), "Cafe " + s, VendorType.RESTAURANT, null, Money.egp("20"));
        UUID cat = vendorApi.addCategory(company.id(), vendor.id(), "Breakfast").id();
        MenuItemView foul = vendorApi.addItem(company.id(), vendor.id(), cat, "Foul", null, Money.egp("40"));
        MenuItemView tea = vendorApi.addItem(company.id(), vendor.id(), cat, "Tea", null, Money.egp("10"));
        pricingApi.createPolicy(company.id(), new SubsidyPolicy(UUID.randomUUID(), "20%", null, PolicyScope.COMPANY, null, SubsidyKind.PERCENTAGE,
                new BigDecimal("20"), null, null, null, null, Set.of(), null, null, null, false, true));
        suffix.put(company.id(), s);
        return new Fixture(company, eve, manager, vendor, foul, tea);
    }

    @Test
    void cashIsBookedOnceAndReturnedOnlyWhenItWasTaken() throws Exception {
        Fixture f = fixture();
        String admin = login(f.company().id(), "admin");
        String manager = login(f.company().id(), "vera");
        String eve = login(f.company().id(), "eve");
        assertThat(post("/api/v1/vendors/" + f.vendor().id() + "/managers", admin, "{\"employeeId\":\"" + f.manager().id() + "\"}").statusCode()).isEqualTo(201);

        OrderView taken = cashOrder(f);
        ordering.transition(f.company().id(), taken.id(), OrderAction.ACCEPT, f.manager().id());
        var before = ledger.wallet(f.company().id(), f.eve().id(), ZonedDateTime.now());
        assertThat(before.ordersLedgerTotal().minus(before.ordersPaidCash())).isEqualTo(before.ordersOwed());

        String received = "/api/v1/payments/cash-desk/" + taken.id() + "/received";
        assertThat(post(received, eve, null).statusCode()).as("the person paying cannot confirm for the restaurant").isEqualTo(403);
        assertThat(post(received, manager, null).statusCode()).isEqualTo(204);
        assertThat(post(received, manager, null).statusCode()).as("pressing twice changes nothing").isEqualTo(204);
        var after = ledger.wallet(f.company().id(), f.eve().id(), ZonedDateTime.now());
        assertThat(after.outstanding()).isEqualTo(before.outstanding());

        ordering.cancelOwn(f.company().id(), f.eve().id(), taken.id());
        assertThat(post("/api/v1/payments/cash-desk/" + taken.id() + "/returned", manager, null).statusCode()).isEqualTo(204);

        OrderView untaken = cashOrder(f);
        assertThat(ordering.cancelOwn(f.company().id(), f.eve().id(), untaken.id()).paymentStatus()).isNotEqualTo(PaymentStatus.REFUND_PENDING);
        assertThat(post("/api/v1/payments/cash-desk/" + untaken.id() + "/returned", manager, null).statusCode()).isEqualTo(409);

        var end = ledger.wallet(f.company().id(), f.eve().id(), ZonedDateTime.now());
        assertThat(end.outstanding()).isEqualTo(Money.egp("0.00"));
        assertThat(end.ordersLedgerTotal()).isEqualTo(Money.egp("0.00"));
        assertThat(end.ordersPaidCash()).isEqualTo(Money.egp("0.00"));
    }

    private OrderView cashOrder(Fixture f) {
        return ordering.placeOrder(f.company().id(), f.eve().id(), new PlaceOrderCommand(f.vendor().id(),
                List.of(new OrderLineInput(f.foul().id(), 1)), null, null, null, null, null, null, "CASH"), null);
    }

    private final java.util.Map<UUID, String> suffix = new java.util.HashMap<>();

    private String login(UUID company, String who) throws Exception {
        String email = who + "@" + suffix.get(company) + ".test";
        var res = post("/api/v1/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        var m = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"").matcher(res.body());
        assertThat(m.find()).as(res.body()).isTrue();
        return m.group(1);
    }

    private HttpResponse<String> post(String path, String token, String body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json")
                .POST(body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) b.header("Authorization", "Bearer " + token);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }
}
