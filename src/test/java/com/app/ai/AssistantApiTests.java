package com.app.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.app.TestcontainersConfig;
import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.ledger.LedgerApi;
import com.app.ordering.OrderView;
import com.app.shared.Money;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.time.ZonedDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** Real PostgreSQL. The built-in assistant (no external service) teaches, remembers and orders the usual meal, in Arabic. */
@SpringBootTest(properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class AssistantApiTests {

    private static final String PASSWORD = "password-12345";

    @Autowired CompanyApi companyApi;
    @Autowired VendorApi vendorApi;
    @Autowired LedgerApi ledger;
    @Autowired AssistantApi assistant;

    private record World(CompanyView company, EmployeeView mohamed, VendorView beshendy) {
        UUID t() { return company.id(); }
    }

    private World world() {
        String s = UUID.randomUUID().toString().substring(0, 8);
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co " + s, "Admin", "admin@" + s + ".test", PASSWORD));
        EmployeeView mohamed = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Mohamed", "mohamed@" + s + ".test", PASSWORD, null));
        VendorView beshendy = vendorApi.createVendor(company.id(), "بشندي Beshendy " + s, VendorType.RESTAURANT, null, Money.egp("20"));
        UUID category = vendorApi.addCategory(company.id(), beshendy.id(), "فطار").id();
        vendorApi.addItem(company.id(), beshendy.id(), category, "فول مدمس Foul medames", null, Money.egp("25"));
        vendorApi.addItem(company.id(), beshendy.id(), category, "طعمية Falafel", null, Money.egp("20"));
        return new World(company, mohamed, beshendy);
    }

    @Test
    void teachTheUsualOrderThenOrderItAndConfirm() {
        World w = world();

        AssistantReply taught = assistant.chat(w.t(), w.mohamed().id(), "ياباشا اوردر كل مره من مطعم بشندي ع سبيل المثال وانت بتطلب ١ فول واحد طعميه");
        assertThat(taught.draft()).isNull();                                  // teaching a habit never creates an order
        assertThat(taught.text()).contains("حفظت");
        assertThat(owes(w)).isEqualTo(Money.egp("0.00"));

        AssistantReply usual = assistant.chat(w.t(), w.mohamed().id(), "اطلب المعتاد من بشندي");
        assertThat(usual.draft()).isNotNull();
        assertThat(usual.draft().lines()).hasSize(2);
        assertThat(usual.draft().itemsTotal()).isEqualTo(Money.egp("45.00"));       // 25 + 20 from the real catalog
        assertThat(usual.draft().employeePays()).isEqualTo(Money.egp("65.00"));     // + 20 delivery, no subsidy policy here
        assertThat(owes(w)).isEqualTo(Money.egp("0.00"));                     // still nothing ordered

        OrderView order = assistant.confirmDraft(w.t(), w.mohamed().id(), usual.draft().id());      // the explicit confirmation
        assertThat(order.employeePays()).isEqualTo(Money.egp("65.00"));
        assertThat(owes(w)).isEqualTo(Money.egp("65.00"));
        assertThatThrownBy(() -> assistant.confirmDraft(w.t(), w.mohamed().id(), usual.draft().id())).hasMessageContaining("DRAFT_ALREADY_USED");
    }

    @Test
    void anOrderInArabicIsPricedFromTheCatalogAndNeverInvented() {
        World w = world();
        AssistantReply reply = assistant.chat(w.t(), w.mohamed().id(), "عايز ٢ فول و ٣ طعميه من بشندي");
        assertThat(reply.draft().itemsTotal()).isEqualTo(Money.egp("110.00"));     // 2 x 25 + 3 x 20
        AssistantReply missing = assistant.chat(w.t(), w.mohamed().id(), "عايز بيتزا");
        assertThat(missing.draft()).isNull();
    }

    @Test
    void theLastOrderBecomesTheUsualWhenNothingWasTaught() {
        World w = world();
        AssistantReply first = assistant.chat(w.t(), w.mohamed().id(), "I want 1 foul and 1 falafel from Beshendy");
        assistant.confirmDraft(w.t(), w.mohamed().id(), first.draft().id());
        AssistantReply again = assistant.chat(w.t(), w.mohamed().id(), "زي كل مرة");
        assertThat(again.draft()).isNotNull();
        assertThat(again.text()).contains("آخر مرة");
    }

    @Test
    void historyIsKeptAndCanBeDeleted() {
        World w = world();
        assistant.chat(w.t(), w.mohamed().id(), "اهلا");
        assertThat(assistant.history(w.t(), w.mohamed().id())).hasSize(2);
        assistant.clearHistory(w.t(), w.mohamed().id());
        assertThat(assistant.history(w.t(), w.mohamed().id())).isEmpty();
    }

    private Money owes(World w) { return ledger.wallet(w.t(), w.mohamed().id(), ZonedDateTime.now()).outstanding(); }
}
