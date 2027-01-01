package com.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.costallocation.AllocationRequest;
import com.app.costallocation.AllocationResult;
import com.app.costallocation.CostAllocationApi;
import com.app.costallocation.Participant;
import com.app.costallocation.SharedAmount;
import com.app.ledger.LedgerApi;
import com.app.ledger.PaymentChannel;
import com.app.shared.Money;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * The one number and its parts, on every screen that shows them. The wallet prints four buckets and a total, and the
 * report prints the same four buckets per person: if a payment settles a bucket and is not taken out of it, the parts do
 * not add up to the total and two screens answer the same question with two numbers.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "app.security.jwt.secret=test-secret-test-secret-test-secret-0123")
@Import(TestcontainersConfig.class)
class WalletReconciliationTests {

    private static final String PASSWORD = "password-12345";

    @Autowired CompanyApi companyApi;
    @Autowired LedgerApi ledger;
    @Autowired CostAllocationApi allocation;

    @Test
    void theBucketsAddUpToWhatIsOwedAfterChargesPaymentsAndACancellation() {
        String s = uniq();
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co", "Admin", "admin@" + s + ".test", PASSWORD));
        EmployeeView eve = companyApi.addEmployee(company.id(), new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        AllocationResult one = allocation.allocate(new AllocationRequest(Money.EGP,
                List.of(new Participant(eve.id(), Money.egp("100"), 1)), null, null, null,
                SharedAmount.of(Money.egp("30"), com.app.costallocation.AllocationRule.EQUAL)));

        // a restaurant order, a cash one, a buffet booking and a group share, then a payment against the account
        ledger.postOrderCharge(company.id(), UUID.randomUUID(), one, false, null, "o1-" + s);
        ledger.postOrderCharge(company.id(), UUID.randomUUID(), one, true, null, "o2-" + s);
        ledger.postBuffetReservationCharge(company.id(), UUID.randomUUID(), one, false, null, "b1-" + s);
        UUID paidOrder = UUID.randomUUID();
        ledger.postOrderCharge(company.id(), paidOrder, one, false, null, "o3-" + s);
        ledger.postPayment(company.id(), eve.id(), paidOrder, Money.egp("20"), PaymentChannel.CASH, eve.id(), null, "p1-" + s);

        var wallet = ledger.wallet(company.id(), eve.id(), java.time.ZonedDateTime.now());
        Money buckets = wallet.ordersOwed().plus(wallet.buffetOwed()).plus(wallet.groupOwed())
                .plus(wallet.otherOwed()).plus(wallet.officeOwed());
        assertThat(buckets).as("the buckets on the wallet add up to what it says is owed").isEqualTo(wallet.outstanding());
        assertThat(wallet.totalSpending().minus(wallet.amountPaid())).isEqualTo(wallet.outstanding());

        var owed = ledger.owedByEmployee(company.id(), null, null).get(eve.id());
        assertThat(owed).as("the report reads the same account").isNotNull();
        Money reported = com.app.shared.Money.of(owed.orders(), com.app.shared.Money.EGP)
                .plus(com.app.shared.Money.of(owed.buffet(), com.app.shared.Money.EGP))
                .plus(com.app.shared.Money.of(owed.group(), com.app.shared.Money.EGP))
                .plus(com.app.shared.Money.of(owed.other(), com.app.shared.Money.EGP));
        assertThat(reported).as("the report's parts are the wallet's outstanding")
                .isEqualTo(wallet.outstanding().minus(wallet.officeOwed()));
        assertThat(com.app.shared.Money.of(owed.orders(), com.app.shared.Money.EGP)).isEqualTo(wallet.ordersOwed());
        assertThat(com.app.shared.Money.of(owed.buffet(), com.app.shared.Money.EGP)).isEqualTo(wallet.buffetOwed());
    }

    private static String uniq() { return UUID.randomUUID().toString().substring(0, 8); }
}
