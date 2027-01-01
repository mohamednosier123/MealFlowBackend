package com.app.ordering;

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

/** Real PostgreSQL: price from catalog, subsidy, ledger charge, idempotency, cancellation and tenant isolation. */
@SpringBootTest(properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class OrderingApiTests {

    private static final String PASSWORD = "password-12345";

    @Autowired CompanyApi companyApi;
    @Autowired VendorApi vendorApi;
    @Autowired PricingApi pricingApi;
    @Autowired LedgerApi ledger;
    @Autowired OrderingApi ordering;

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
        return new Fixture(company, eve, manager, vendor, foul, tea);
    }

    private OrderView place(Fixture f, String key) {
        return ordering.placeOrder(f.company().id(), f.eve().id(), new PlaceOrderCommand(f.vendor().id(),
                List.of(new OrderLineInput(f.foul().id(), 2), new OrderLineInput(f.tea().id(), 1)), "no onions"), key);
    }

    @Test
    void anOrderIsPricedFromTheCatalogSubsidizedAndChargedOnce() {
        Fixture f = fixture();
        OrderView order = place(f, "k-" + f.eve().id());

        assertThat(order.status()).isEqualTo(OrderStatus.SUBMITTED);
        assertThat(order.paymentStatus()).isEqualTo(PaymentStatus.UNPAID);          // submitting never marks paid
        assertThat(order.itemsTotal()).isEqualTo(Money.egp("90.00"));              // 2 x 40 + 10
        assertThat(order.companySubsidy()).isEqualTo(Money.egp("18.00"));          // 20% of 90
        assertThat(order.employeePays()).isEqualTo(Money.egp("92.00"));            // 90 + 20 delivery - 18

        var wallet = ledger.wallet(f.company().id(), f.eve().id(), ZonedDateTime.now());
        assertThat(wallet.outstanding()).isEqualTo(Money.egp("92.00"));
        assertThat(wallet.companyContributions()).isEqualTo(Money.egp("18.00"));
        // The parts of the wallet are the wallet: a screen that prints them next to the total must add up.
        assertThat(wallet.ordersOwed().plus(wallet.buffetOwed()).plus(wallet.groupOwed()).plus(wallet.otherOwed()))
                .as("the buckets sum to the outstanding amount")
                .isEqualTo(wallet.outstanding());
        // And the report reads the same answer, so the two screens cannot tell different stories.
        var owedForReport = ledger.owedByEmployee(f.company().id(), null, null).get(f.eve().id());
        assertThat(owedForReport.total())
                .as("the unified report's owed total is the wallet's outstanding")
                .isEqualByComparingTo(wallet.outstanding().amount());
    }

    @Test
    void retryingWithTheSameKeyReturnsTheSameOrderAndDoesNotChargeAgain() {
        Fixture f = fixture();
        OrderView first = place(f, "same-key");
        OrderView second = place(f, "same-key");
        assertThat(second.id()).isEqualTo(first.id());
        assertThat(ledger.wallet(f.company().id(), f.eve().id(), ZonedDateTime.now()).outstanding()).isEqualTo(Money.egp("92.00"));
    }

    @Test
    void cancellingIsTheEmployeesCallUntilTheKitchenStartsThenItIsARequest() {
        Fixture f = fixture();
        OrderView cancelled = ordering.cancelOwn(f.company().id(), f.eve().id(), place(f, null).id());
        assertThat(cancelled.status()).isEqualTo(OrderStatus.CANCELLED);
        var afterCancel = ledger.wallet(f.company().id(), f.eve().id(), ZonedDateTime.now());
        assertThat(afterCancel.outstanding()).isEqualTo(Money.egp("0.00"));
        assertThat(afterCancel.ordersOwed().plus(afterCancel.buffetOwed()).plus(afterCancel.groupOwed()).plus(afterCancel.otherOwed()))
                .as("a cancellation moves the buckets with the total")
                .isEqualTo(afterCancel.outstanding());

        // accepted but not started: still his to call off
        OrderView accepted = ordering.transition(f.company().id(), place(f, null).id(), OrderAction.ACCEPT, f.manager().id());
        assertThat(ordering.cancelOwn(f.company().id(), f.eve().id(), accepted.id()).status()).isEqualTo(OrderStatus.CANCELLED);

        // preparing: the ask goes to the kitchen, and the order keeps running until the kitchen answers
        OrderView accepted2 = ordering.transition(f.company().id(), place(f, null).id(), OrderAction.ACCEPT, f.manager().id());
        OrderView preparing = ordering.transition(f.company().id(), accepted2.id(), OrderAction.PREPARE, f.manager().id());
        OrderView asked = ordering.cancelOwn(f.company().id(), f.eve().id(), preparing.id());
        assertThat(asked.status()).isEqualTo(OrderStatus.PREPARING);
        assertThat(asked.cancelRequestStatus()).isEqualTo("PENDING");

        // the kitchen says no: the order carries on
        OrderView refused = ordering.decideCancelRequest(f.company().id(), preparing.id(), f.manager().id(), false);
        assertThat(refused.status()).isEqualTo(OrderStatus.PREPARING);
        assertThat(refused.cancelRequestStatus()).isEqualTo("REJECTED");

        // and the employee asks again, the kitchen says yes, and the money goes back
        assertThat(ordering.cancelOwn(f.company().id(), f.eve().id(), preparing.id()).cancelRequestStatus()).isEqualTo("PENDING");
        OrderView stopped = ordering.decideCancelRequest(f.company().id(), preparing.id(), f.manager().id(), true);
        assertThat(stopped.status()).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void rejectingAnOrderReleasesTheCharge() {
        Fixture f = fixture();
        ordering.transition(f.company().id(), place(f, null).id(), OrderAction.REJECT, f.manager().id());
        assertThat(ledger.wallet(f.company().id(), f.eve().id(), ZonedDateTime.now()).outstanding()).isEqualTo(Money.egp("0.00"));
    }

    @Test
    void anUnavailableItemBlocksTheOrderAndNothingIsCharged() {
        Fixture f = fixture();
        vendorApi.updateItem(f.company().id(), f.tea().id(), null, null, false);
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, () -> place(f, null));
        assertThat(ledger.wallet(f.company().id(), f.eve().id(), ZonedDateTime.now()).outstanding()).isEqualTo(Money.egp("0.00"));
    }

    @Test
    void otherCompaniesCannotSeeOrOrderFromThisVendor() {
        Fixture f = fixture();
        Fixture other = fixture();
        OrderView order = place(f, null);
        assertThat(ordering.findOrder(other.company().id(), order.id())).isEmpty();
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class, () -> ordering.placeOrder(other.company().id(), other.eve().id(),
                new PlaceOrderCommand(f.vendor().id(), List.of(new OrderLineInput(f.foul().id(), 1)), null), null));
    }
}
