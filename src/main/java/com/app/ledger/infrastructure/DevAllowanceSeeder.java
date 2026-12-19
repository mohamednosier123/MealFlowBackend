package com.app.ledger.infrastructure;

import com.app.company.DemoTenantSeeded;
import com.app.ledger.AllowancePolicy;
import com.app.ledger.LedgerApi;
import com.app.shared.Money;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Demo allowance for local development only. */
@Component
@Profile("dev")
class DevAllowanceSeeder {

    private final LedgerApi ledger;

    DevAllowanceSeeder(LedgerApi ledger) { this.ledger = ledger; }

    @EventListener
    void on(DemoTenantSeeded event) {
        if (ledger.companyAllowance(event.tenantId()).isPresent()) return;   // never overwrite an administrator's setting
        ledger.setAllowance(event.tenantId(), new AllowancePolicy(null, Money.egp("600"), Money.egp("150"), null));
    }
}
