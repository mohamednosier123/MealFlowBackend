package com.app.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.app.TestcontainersConfig;
import com.app.ai.AssistantApi;
import com.app.ai.AssistantReply;
import com.app.ai.CallAnalysisView;
import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.Role;
import com.app.ledger.LedgerApi;
import com.app.notification.NotificationApi;
import com.app.shared.Money;
import com.app.vendor.MenuItemView;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Real PostgreSQL: sharing an order that was already placed, and calling the vendor (phone or app) with what the vendor said understood. */
@SpringBootTest(properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class CallsAndSharingTests {

    private static final String PASSWORD = "password-12345";

    @Autowired CompanyApi companyApi;
    @Autowired VendorApi vendorApi;
    @Autowired OrderingApi ordering;
    @Autowired GroupOrderApi groups;
    @Autowired OrderCallApi calls;
    @Autowired AssistantApi assistant;
    @Autowired LedgerApi ledger;
    @Autowired NotificationApi notifications;

    private record World(CompanyView company, EmployeeView mohamed, EmployeeView ahmed, EmployeeView manager, VendorView vendor, MenuItemView foul, MenuItemView falafel) {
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
                vendorApi.addItem(company.id(), vendor.id(), cat, "Falafel", null, Money.egp("15")));
    }

    private Money owes(World w, EmployeeView e) { return ledger.wallet(w.t(), e.id(), ZonedDateTime.now()).outstanding(); }

    @Test
    void anOrderAlreadyPlacedCanBeSharedAndColleaguesAddTheirItems() {
        World w = world();
        OrderView single = ordering.placeOrder(w.t(), w.mohamed().id(), new PlaceOrderCommand(w.vendor().id(), List.of(new OrderLineInput(w.foul().id(), 2)), null), null);
        ordering.transition(w.t(), single.id(), OrderAction.ACCEPT, w.manager().id());
        assertThat(owes(w, w.mohamed())).isEqualTo(Money.egp("60.00"));                  // 2 x 20 + 20 delivery

        GroupOrderView shared = groups.shareOrder(w.t(), w.mohamed().id(), single.id());
        assertThat(shared.status()).isEqualTo(GroupOrderStatus.ACCEPTED);               // same stage as the original
        assertThat(shared.consolidated()).extracting(OrderLineView::quantity).containsExactly(2);
        assertThat(owes(w, w.mohamed())).isEqualTo(Money.egp("60.00"));                  // nothing is charged twice
        assertThat(ordering.findOrder(w.t(), single.id()).orElseThrow().status()).isEqualTo(OrderStatus.SHARED);
        assertThat(ordering.orders(w.t(), null, 0, 50)).noneMatch(o -> o.id().equals(single.id()));   // the vendor sees only the shared order

        groups.join(w.t(), w.ahmed().id(), shared.shareCode());
        groups.setMyItems(w.t(), w.ahmed().id(), shared.id(), List.of(new OrderLineInput(w.falafel().id(), 1)));    // adding is still allowed
        assertThat(owes(w, w.mohamed())).isEqualTo(Money.egp("50.00"));                  // 40 + half of the delivery
        assertThat(owes(w, w.ahmed())).isEqualTo(Money.egp("25.00"));                    // 15 + half of the delivery

        assertThatThrownBy(() -> groups.shareOrder(w.t(), w.ahmed().id(), single.id())).isInstanceOf(RuntimeException.class);   // not his order
    }

    @Test
    void aPhoneCallNeedsANumberAndAnAppCallRingsTheVendor() {
        World w = world();
        OrderView order = ordering.placeOrder(w.t(), w.mohamed().id(), new PlaceOrderCommand(w.vendor().id(), List.of(new OrderLineInput(w.foul().id(), 1)), null), null);

        assertThatThrownBy(() -> calls.start(w.t(), w.mohamed().id(), "ORDER", order.id(), CallChannel.PHONE)).hasMessageContaining("NO_VENDOR_PHONE");
        vendorApi.setPhone(w.t(), w.vendor().id(), "+20 100 000 0001");
        CallView phone = calls.start(w.t(), w.mohamed().id(), "ORDER", order.id(), CallChannel.PHONE);
        assertThat(phone.vendorPhone()).isEqualTo("+201000000001");
        assertThat(phone.status()).isEqualTo("DIALED");

        CallView app = calls.start(w.t(), w.mohamed().id(), "ORDER", order.id(), CallChannel.APP);
        assertThat(app.roomUrl()).startsWith("https://meet.jit.si/mealflow-");
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(notifications.list(w.t(), w.manager().id(), 0, 20)).anyMatch(n -> n.type().equals("VENDOR_CALL") && n.targetId().equals(app.id().toString())));
        assertThat(calls.answer(w.t(), w.manager().id(), app.id()).status()).isEqualTo("ANSWERED");
        assertThatThrownBy(() -> calls.start(w.t(), w.ahmed().id(), "ORDER", order.id(), CallChannel.APP)).isInstanceOf(RuntimeException.class);   // not his order
    }

    @Test
    void whatTheVendorSaidOnTheCallIsUnderstoodRecordedAndAnsweredLater() {
        World w = world();
        vendorApi.setPhone(w.t(), w.vendor().id(), "+201000000001");
        GroupOrderView group = groups.create(w.t(), w.mohamed().id(), w.vendor().id(), "Breakfast");
        groups.join(w.t(), w.ahmed().id(), group.shareCode());
        groups.setMyItems(w.t(), w.mohamed().id(), group.id(), List.of(new OrderLineInput(w.foul().id(), 1)));
        groups.confirm(w.t(), w.mohamed().id(), group.id());
        CallView call = calls.start(w.t(), w.mohamed().id(), "GROUP", group.id(), CallChannel.PHONE);

        CallAnalysisView understood = assistant.analyzeCall(w.t(), w.mohamed().id(), call.id(), "كلمتهم قالوا تمام الأوردر هيوصل بعد ٢٠ دقيقة");
        assertThat(understood.outcome()).isEqualTo("CONFIRMED");
        assertThat(understood.etaMinutes()).isEqualTo(20);
        assertThat(calls.latestEta(w.t(), "GROUP", group.id())).contains(20);

        assertThat(groups.messages(w.t(), w.ahmed().id(), group.id(), null)).anyMatch(m -> m.kind() == GroupMessageKind.CALL_NOTE && "CONFIRMED".equals(m.status()));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(notifications.list(w.t(), w.ahmed().id(), 0, 20)).anyMatch(n -> n.type().equals("CALL_OUTCOME")));

        AssistantReply where = assistant.chat(w.t(), w.mohamed().id(), "ياباشا الاوردر وصل فين");
        assertThat(where.text()).contains("20 دقيقة");
    }
}
