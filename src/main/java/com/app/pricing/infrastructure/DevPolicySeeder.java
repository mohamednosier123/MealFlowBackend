package com.app.pricing.infrastructure;

import com.app.company.DemoTenantSeeded;
import com.app.pricing.PolicyScope;
import com.app.pricing.PricingApi;
import com.app.pricing.SubsidyKind;
import com.app.pricing.SubsidyPolicy;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Demo subsidy policies for local development only. */
@Component
@Profile("dev")
class DevPolicySeeder {

    private final PricingApi pricing;

    DevPolicySeeder(PricingApi pricing) { this.pricing = pricing; }

    @EventListener
    void on(DemoTenantSeeded event) {
        if (!pricing.listPolicies(event.tenantId()).isEmpty()) return;
        pricing.createPolicy(event.tenantId(), new SubsidyPolicy(UUID.randomUUID(), "Company pays 20% of meals", "الشركة تدفع 20% من الأصناف", PolicyScope.COMPANY, null,
                SubsidyKind.PERCENTAGE, new BigDecimal("20"), null, null, null, null, Set.of(), null, null, null, false, true));
        pricing.createPolicy(event.tenantId(), new SubsidyPolicy(UUID.randomUUID(), "Company pays half of delivery", "الشركة تدفع نص التوصيل", PolicyScope.COMPANY, null,
                SubsidyKind.DELIVERY_FEE_PERCENTAGE, new BigDecimal("50"), null, null, null, null, Set.of(), null, null, null, false, true));
    }
}
