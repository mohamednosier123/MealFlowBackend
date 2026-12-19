package com.app.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.app.TestcontainersConfig;
import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.Role;
import com.app.ledger.LedgerApi;
import com.app.shared.Money;
import com.app.vendor.MenuItemView;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Real PostgreSQL. The scenario: Mohamed and Ahmed order together from one restaurant. */
@SpringBootTest(properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class GroupOrderApiTests {

    private static final String PASSWORD = "password-12345";

    @Autowired CompanyApi companyApi;
    @Autowired VendorApi vendorApi;
    @Autowired LedgerApi ledger;
    @Autowired GroupOrderApi groups;

    private record World(CompanyView company, EmployeeView mohamed, EmployeeView ahmed, EmployeeView manager, VendorView vendor,
                         MenuItemView foul, MenuItemView falafel, MenuItemView potato) {
        UUID t() { return company.id(); }
    }

    private World world() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co " + s, "Admin", "admin@" + s + ".test", PASSWORD));
        EmployeeView mohamed = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Mohamed", "mohamed@" + s + ".test", PASSWORD, null));
        EmployeeView ahmed = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Ahmed", "ahmed@" + s + ".test", PASSWORD, null));
        EmployeeView manager = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Vera", "vera@" + s + ".test", PASSWORD, null, Set.of(Role.VENDOR_MANAGER)));
        VendorView vendor = vendorApi.createVendor(company.id(), "Restaurant X " + s, VendorType.RESTAURANT, null, Money.egp("20"));
        UUID cat = vendorApi.addCategory(company.id(), vendor.id(), "Breakfast").id();
        return new World(company, mohamed, ahmed, manager, vendor,
                vendorApi.addItem(company.id(), vendor.id(), cat, "Foul", null, Money.egp("20")),
                vendorApi.addItem(company.id(), vendor.id(), cat, "Falafel", null, Money.egp("15")),
                vendorApi.addItem(company.id(), vendor.id(), cat, "Potato", null, Money.egp("25")));
    }

    private Money owes(World w, EmployeeView e) { return ledger.wallet(w.t(), e.id(), ZonedDateTime.now()).outstanding(); }

    private static List<OrderLineInput> items(Object... pairs) {
        java.util.ArrayList<OrderLineInput> list = new java.util.ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) list.add(new OrderLineInput(((MenuItemView) pairs[i]).id(), (Integer) pairs[i + 1]));
        return list;
    }

    @Test
    void mohamedAndAhmedOrderTogetherAndEachSeesWhatTheyMustPay() {
        World w = world();
        GroupOrderView order = groups.create(w.t(), w.mohamed().id(), w.vendor().id(), "Breakfast");
        groups.setMyItems(w.t(), w.mohamed().id(), order.id(), items(w.foul(), 1, w.falafel(), 2));

        GroupOrderView joined = groups.join(w.t(), w.ahmed().id(), order.shareCode().toLowerCase());   // codes are not case sensitive
        assertThat(joined.members()).hasSize(2);
        GroupOrderView afterAhmed = groups.setMyItems(w.t(), w.ahmed().id(), order.id(), items(w.falafel(), 1, w.potato(), 1));

        assertThat(afterAhmed.status()).isEqualTo(GroupOrderStatus.OPEN);
        assertThat(owes(w, w.mohamed())).isEqualTo(Money.egp("0.00"));                       // nothing is charged before confirmation

        // what the vendor prepares: 1 foul, 3 falafel, 1 potato
        assertThat(afterAhmed.consolidated()).extracting(OrderLineView::quantity).containsExactlyInAnyOrder(1, 3, 1);

        // each person's share: items + half of the 20 delivery
        GroupMemberView mohamed = afterAhmed.members().stream().filter(m -> m.employeeId().equals(w.mohamed().id())).findFirst().orElseThrow();
        GroupMemberView ahmed = afterAhmed.members().stream().filter(m -> m.employeeId().equals(w.ahmed().id())).findFirst().orElseThrow();
        assertThat(mohamed.employeePays()).isEqualTo(Money.egp("60.00"));   // 20 + 30 + 10
        assertThat(ahmed.employeePays()).isEqualTo(Money.egp("50.00"));     // 15 + 25 + 10
        assertThat(afterAhmed.employeesPay()).isEqualTo(Money.egp("110.00"));

        // any participant can confirm: Ahmed does it, and both are charged
        GroupOrderView confirmed = groups.confirm(w.t(), w.ahmed().id(), order.id());
        assertThat(confirmed.status()).isEqualTo(GroupOrderStatus.SUBMITTED);
        assertThat(owes(w, w.mohamed())).isEqualTo(Money.egp("60.00"));
        assertThat(owes(w, w.ahmed())).isEqualTo(Money.egp("50.00"));
    }

    @Test
    void itemsCanStillBeAddedAfterConfirmationUntilTheKitchenIsFinished() {
        World w = world();
        GroupOrderView order = groups.create(w.t(), w.mohamed().id(), w.vendor().id(), null);
        groups.setMyItems(w.t(), w.mohamed().id(), order.id(), items(w.foul(), 1));
        groups.join(w.t(), w.ahmed().id(), order.shareCode());
        groups.setMyItems(w.t(), w.ahmed().id(), order.id(), items(w.falafel(), 1));
        groups.confirm(w.t(), w.mohamed().id(), order.id());
        assertThat(owes(w, w.ahmed())).isEqualTo(Money.egp("25.00"));        // 15 + 10

        // Ahmed asks for one more potato after the order was sent: his charge is replaced, Mohamed's is unchanged
        groups.setMyItems(w.t(), w.ahmed().id(), order.id(), items(w.falafel(), 1, w.potato(), 1));
        assertThat(owes(w, w.ahmed())).isEqualTo(Money.egp("50.00"));        // 15 + 25 + 10
        assertThat(owes(w, w.mohamed())).isEqualTo(Money.egp("30.00"));      // 20 + 10

        groups.transition(w.t(), order.id(), OrderAction.ACCEPT, w.manager().id());
        groups.setMyItems(w.t(), w.mohamed().id(), order.id(), items(w.foul(), 1, w.falafel(), 1));      // still allowed
        // reducing is no longer allowed once the vendor accepted
        assertThatThrownBy(() -> groups.setMyItems(w.t(), w.ahmed().id(), order.id(), items(w.falafel(), 1))).hasMessageContaining("ORDER_LOCKED");

        groups.transition(w.t(), order.id(), OrderAction.PREPARE, w.manager().id());
        groups.setMyItems(w.t(), w.ahmed().id(), order.id(), items(w.falafel(), 1, w.potato(), 2));      // adding while preparing
        groups.transition(w.t(), order.id(), OrderAction.MARK_READY, w.manager().id());
        assertThatThrownBy(() -> groups.setMyItems(w.t(), w.ahmed().id(), order.id(), items(w.falafel(), 1, w.potato(), 3))).hasMessageContaining("ORDER_LOCKED");
        assertThatThrownBy(() -> groups.join(w.t(), w.manager().id(), order.shareCode())).hasMessageContaining("GROUP_CLOSED");
    }

    @Test
    void cancellingBeforeTheVendorAcceptsGivesEveryoneTheirMoneyBack() {
        World w = world();
        GroupOrderView order = groups.create(w.t(), w.mohamed().id(), w.vendor().id(), null);
        groups.setMyItems(w.t(), w.mohamed().id(), order.id(), items(w.foul(), 1));
        groups.join(w.t(), w.ahmed().id(), order.shareCode());
        groups.setMyItems(w.t(), w.ahmed().id(), order.id(), items(w.potato(), 1));
        groups.confirm(w.t(), w.mohamed().id(), order.id());
        assertThat(owes(w, w.ahmed())).isEqualTo(Money.egp("35.00"));

        assertThatThrownBy(() -> groups.cancel(w.t(), w.ahmed().id(), order.id())).hasMessageContaining("Only the person who started");
        groups.cancel(w.t(), w.mohamed().id(), order.id());
        assertThat(owes(w, w.mohamed())).isEqualTo(Money.egp("0.00"));
        assertThat(owes(w, w.ahmed())).isEqualTo(Money.egp("0.00"));
    }

    @Test
    void anOrderCannotBeConfirmedEmptyAndOutsidersCannotSeeOrJoinIt() {
        World w = world();
        World other = world();
        GroupOrderView order = groups.create(w.t(), w.mohamed().id(), w.vendor().id(), null);
        assertThatThrownBy(() -> groups.confirm(w.t(), w.mohamed().id(), order.id())).hasMessageContaining("ORDER_EMPTY");
        assertThatThrownBy(() -> groups.join(other.t(), other.mohamed().id(), order.shareCode())).isInstanceOf(RuntimeException.class);
        assertThat(groups.find(other.t(), order.id())).isEmpty();
        assertThatThrownBy(() -> groups.setMyItems(w.t(), w.ahmed().id(), order.id(), items(w.foul(), 1))).isInstanceOf(RuntimeException.class); // not a member
    }

    @Test
    void anUnavailableItemCannotBeAdded() {
        World w = world();
        GroupOrderView order = groups.create(w.t(), w.mohamed().id(), w.vendor().id(), null);
        vendorApi.updateItem(w.t(), w.potato().id(), null, null, false);
        assertThatThrownBy(() -> groups.setMyItems(w.t(), w.mohamed().id(), order.id(), items(w.potato(), 1))).hasMessageContaining("ITEM_UNAVAILABLE");
    }
}
