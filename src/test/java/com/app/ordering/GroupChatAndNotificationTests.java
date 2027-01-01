package com.app.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.app.TestcontainersConfig;
import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.Role;
import com.app.notification.NotificationApi;
import com.app.notification.NotificationView;
import com.app.shared.Money;
import com.app.vendor.MenuItemView;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Real PostgreSQL. Chat of a shared order, and who is notified of what (notifications are sent after commit, so the tests wait for them). */
@SpringBootTest(properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class GroupChatAndNotificationTests {

    private static final String PASSWORD = "password-12345";

    @Autowired CompanyApi companyApi;
    @Autowired VendorApi vendorApi;
    @Autowired GroupOrderApi groups;
    @Autowired OrderingApi ordering;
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

    private List<NotificationView> inbox(World w, EmployeeView e) { return notifications.list(w.t(), e.id(), 0, 50); }

    private boolean has(World w, EmployeeView e, NotificationType type) { return inbox(w, e).stream().anyMatch(n -> n.type().equals(type.name())); }

    private enum NotificationType { GROUP_INVITED, GROUP_CONFIRMED, GROUP_STATUS, GROUP_NUDGE, GROUP_MESSAGE, VENDOR_NEW_ORDER, VENDOR_ORDER_UPDATED, ORDER_STATUS }

    @Test
    void theChatShowsMessagesAndWhatHappenedToTheOrder() {
        World w = world();
        GroupOrderView order = groups.create(w.t(), w.mohamed().id(), w.vendor().id(), "Breakfast");
        groups.join(w.t(), w.ahmed().id(), order.shareCode());
        groups.setMyItems(w.t(), w.ahmed().id(), order.id(), List.of(new OrderLineInput(w.falafel().id(), 1)));
        groups.sendMessage(w.t(), w.mohamed().id(), order.id(), "Please add your items, I will confirm in 5 minutes");
        groups.confirm(w.t(), w.mohamed().id(), order.id());
        groups.transition(w.t(), order.id(), OrderAction.ACCEPT, w.manager().id());

        List<GroupMessageView> chat = groups.messages(w.t(), w.ahmed().id(), order.id(), null);
        assertThat(chat).extracting(GroupMessageView::kind).containsExactly(GroupMessageKind.JOINED, GroupMessageKind.ITEMS_CHANGED,
                GroupMessageKind.TEXT, GroupMessageKind.CONFIRMED, GroupMessageKind.STATUS);
        assertThat(chat.get(1).payload()).contains("+1× Falafel");
        assertThat(chat.get(1).senderName()).isEqualTo("Ahmed");
        assertThat(chat.get(4).status()).isEqualTo("ACCEPTED");

        // only what is new
        assertThat(groups.messages(w.t(), w.ahmed().id(), order.id(), chat.get(3).createdAt())).hasSize(1);
        // outsiders cannot read it
        assertThatThrownBy(() -> groups.messages(w.t(), w.manager().id(), order.id(), null)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void askingOthersToAddItemsNotifiesOnlyThoseWhoHaveNotChosen() {
        World w = world();
        GroupOrderView order = groups.create(w.t(), w.mohamed().id(), w.vendor().id(), "Breakfast");
        groups.invite(w.t(), w.mohamed().id(), order.id(), w.ahmed().id());
        groups.setMyItems(w.t(), w.mohamed().id(), order.id(), List.of(new OrderLineInput(w.foul().id(), 1)));

        groups.nudge(w.t(), w.mohamed().id(), order.id());

        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(has(w, w.ahmed(), NotificationType.GROUP_INVITED)).isTrue();    // invited
            assertThat(has(w, w.ahmed(), NotificationType.GROUP_NUDGE)).isTrue();      // asked to add items
        });
        assertThat(has(w, w.mohamed(), NotificationType.GROUP_NUDGE)).isFalse();        // not the person asking
    }

    @Test
    void theVendorIsToldWhenAnOrderArrivesAndEveryoneFollowsEachStage() {
        World w = world();
        GroupOrderView order = groups.create(w.t(), w.mohamed().id(), w.vendor().id(), "Breakfast");
        groups.join(w.t(), w.ahmed().id(), order.shareCode());
        groups.setMyItems(w.t(), w.mohamed().id(), order.id(), List.of(new OrderLineInput(w.foul().id(), 1)));
        groups.setMyItems(w.t(), w.ahmed().id(), order.id(), List.of(new OrderLineInput(w.falafel().id(), 1)));
        notifications.registerDevice(w.t(), w.ahmed().id(), "token-" + UUID.randomUUID(), "android", "ar");   // Ahmed uses the app in Arabic

        groups.confirm(w.t(), w.mohamed().id(), order.id());
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> {
            assertThat(has(w, w.manager(), NotificationType.VENDOR_NEW_ORDER)).isTrue();   // the vendor receives the order
            assertThat(has(w, w.ahmed(), NotificationType.GROUP_CONFIRMED)).isTrue();
        });

        // an item added after the order was sent reaches the vendor too
        groups.setMyItems(w.t(), w.ahmed().id(), order.id(), List.of(new OrderLineInput(w.falafel().id(), 2)));
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(has(w, w.manager(), NotificationType.VENDOR_ORDER_UPDATED)).isTrue());

        groups.transition(w.t(), order.id(), OrderAction.ACCEPT, w.manager().id());
        groups.transition(w.t(), order.id(), OrderAction.PREPARE, w.manager().id());
        groups.transition(w.t(), order.id(), OrderAction.MARK_READY, w.manager().id());
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(inbox(w, w.ahmed()).stream().filter(n -> n.type().equals("GROUP_STATUS")).map(NotificationView::title))
                        .contains("المطعم قبل طلبك", "جاري تحضير طلبك", "طلبك جاهز"));     // wording follows the person's language
        assertThat(inbox(w, w.mohamed()).stream().filter(n -> n.type().equals("GROUP_STATUS")).map(NotificationView::title))
                .contains("المطعم قبل طلبك");                                              // no device: Arabic, the product default
    }

    @Test
    void anIndividualOrderNotifiesTheVendorThenTheEmployee() {
        World w = world();
        OrderView order = ordering.placeOrder(w.t(), w.mohamed().id(), new PlaceOrderCommand(w.vendor().id(), List.of(new OrderLineInput(w.foul().id(), 2)), null), null);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(has(w, w.manager(), NotificationType.VENDOR_NEW_ORDER)).isTrue());

        ordering.transition(w.t(), order.id(), OrderAction.ACCEPT, w.manager().id());
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(has(w, w.mohamed(), NotificationType.ORDER_STATUS)).isTrue());

        notifications.markAllRead(w.t(), w.mohamed().id());
        assertThat(notifications.unreadCount(w.t(), w.mohamed().id())).isZero();
    }
}
