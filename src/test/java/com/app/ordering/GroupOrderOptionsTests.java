package com.app.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.app.TestcontainersConfig;
import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.vendor.MenuItemView;
import com.app.vendor.ModifierApi;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Sizes and add-ons inside a shared order, against a real PostgreSQL. */
@SpringBootTest(properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class GroupOrderOptionsTests {

    private static final String PASSWORD = "password-12345";

    @Autowired CompanyApi companyApi;
    @Autowired VendorApi vendorApi;
    @Autowired ModifierApi modifiers;
    @Autowired GroupOrderApi groups;

    @Test
    void theSameDishWithDifferentOptionsIsPricedPerOptionAndStaysSeparateForTheKitchen() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co " + s, "Admin", "admin@" + s + ".test", PASSWORD));
        UUID t = company.id();
        EmployeeView mohamed = companyApi.addEmployee(t, new AddEmployeeCommand("Mohamed", "mohamed@" + s + ".test", PASSWORD, null));
        EmployeeView ahmed = companyApi.addEmployee(t, new AddEmployeeCommand("Ahmed", "ahmed@" + s + ".test", PASSWORD, null));
        VendorView vendor = vendorApi.createVendor(t, "Burger " + s, VendorType.RESTAURANT, null, Money.egp("20"));
        UUID cat = vendorApi.addCategory(t, vendor.id(), "Burgers").id();
        MenuItemView burger = vendorApi.addItem(t, vendor.id(), cat, "Burger", null, Money.egp("100"));

        ModifierApi.GroupView size = modifiers.createGroup(t, burger.id(), "Size", false, true, 1, 1);
        UUID small = modifiers.addOption(t, size.id(), "Small", Money.egp("0")).id();
        UUID large = modifiers.addOption(t, size.id(), "Large", Money.egp("15")).id();
        ModifierApi.GroupView extras = modifiers.createGroup(t, burger.id(), "Extras", true, false, 0, 2);
        UUID cheese = modifiers.addOption(t, extras.id(), "Cheese", Money.egp("5")).id();

        GroupOrderView order = groups.create(t, mohamed.id(), vendor.id(), "Lunch");

        // a required choice cannot be skipped
        assertThatThrownBy(() -> groups.setMyItems(t, mohamed.id(), order.id(), List.of(new OrderLineInput(burger.id(), 1))))
                .isInstanceOf(DomainException.class).hasMessageContaining("MODIFIER_REQUIRED");

        groups.setMyItems(t, mohamed.id(), order.id(), List.of(new OrderLineInput(burger.id(), 1, List.of(large, cheese))));
        groups.join(t, ahmed.id(), order.shareCode());
        GroupOrderView view = groups.setMyItems(t, ahmed.id(), order.id(), List.of(new OrderLineInput(burger.id(), 1, List.of(small))));

        // the kitchen sees two different burgers
        assertThat(view.consolidated()).hasSize(2);
        assertThat(view.consolidated()).extracting(OrderLineView::options).containsExactlyInAnyOrder("Large, Cheese", "Small");

        GroupMemberView m = view.members().stream().filter(x -> x.employeeId().equals(mohamed.id())).findFirst().orElseThrow();
        GroupMemberView a = view.members().stream().filter(x -> x.employeeId().equals(ahmed.id())).findFirst().orElseThrow();
        assertThat(m.itemsTotal()).isEqualTo(Money.egp("120.00"));    // 100 + 15 + 5
        assertThat(a.itemsTotal()).isEqualTo(Money.egp("100.00"));
        assertThat(m.lines().get(0).optionIds()).containsExactlyInAnyOrder(large, cheese);

        // the same options chosen again are the same line (quantity goes up, nothing is duplicated)
        GroupOrderView twice = groups.setMyItems(t, mohamed.id(), order.id(), List.of(new OrderLineInput(burger.id(), 2, List.of(cheese, large))));
        GroupMemberView m2 = twice.members().stream().filter(x -> x.employeeId().equals(mohamed.id())).findFirst().orElseThrow();
        assertThat(m2.lines()).hasSize(1);
        assertThat(m2.itemsTotal()).isEqualTo(Money.egp("240.00"));
    }
}
