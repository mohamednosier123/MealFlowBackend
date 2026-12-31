package com.app.pricing.api;

import com.app.ledger.AllowancePolicy;
import com.app.ledger.LedgerApi;
import com.app.pricing.PolicyScope;
import com.app.pricing.PricingApi;
import com.app.pricing.SubsidyKind;
import com.app.pricing.SubsidyPolicy;
import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.shared.TenantContext;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The company's allowance rules in one place: what share of the food the company pays, what share of the delivery,
 * and the caps that bound it. The rules already live as policies and allowance limits, so this is the single door an
 * administrator opens to change them, and the quote and the order keep reading the same records.
 */
@RestController
@RequestMapping("/api/v1/allowance-settings")
@PreAuthorize("hasRole('COMPANY_ADMIN')")
class AllowanceSettingsController {

    private static final String MEAL_POLICY_NAME = "Company pays a share of meals";
    private static final String DELIVERY_POLICY_NAME = "Company pays a share of delivery";

    /** Percentages are 0-100; a cap of null means no cap. */
    record Settings(BigDecimal mealPercent, BigDecimal deliveryPercent, BigDecimal dailyCap, BigDecimal monthlyCap,
                    BigDecimal perOrderCap, Boolean blockWhenExceeded) {}

    private final PricingApi pricing;
    private final LedgerApi ledger;

    AllowanceSettingsController(PricingApi pricing, LedgerApi ledger) {
        this.pricing = pricing;
        this.ledger = ledger;
    }

    @GetMapping
    Settings read() {
        UUID tenant = TenantContext.require();
        List<SubsidyPolicy> policies = pricing.listPolicies(tenant);
        AllowancePolicy allowance = ledger.companyAllowance(tenant).orElse(new AllowancePolicy(null, null, null, null));
        return new Settings(percent(policies, SubsidyKind.PERCENTAGE), percent(policies, SubsidyKind.DELIVERY_FEE_PERCENTAGE),
                amount(allowance.dailyAmount()), amount(allowance.monthlyAmount()), amount(allowance.perOrderCap()),
                blocks(policies));
    }

    // PUT is the right verb for "this is the whole setting now". POST and PATCH are the same call, declared
    // separately because Spring takes one mapping annotation per method, so a client reaching for either one saves
    // instead of getting a 405.
    @PutMapping
    Settings put(@RequestBody Settings r) { return update(r); }

    @PostMapping
    Settings post(@RequestBody Settings r) { return update(r); }

    @PatchMapping
    Settings patch(@RequestBody Settings r) { return update(r); }

    private Settings update(Settings r) {
        UUID tenant = TenantContext.require();
        BigDecimal meal = requirePercent(r.mealPercent(), "mealPercent");
        BigDecimal delivery = requirePercent(r.deliveryPercent(), "deliveryPercent");
        Money daily = requireCap(r.dailyCap(), "dailyCap");
        Money monthly = requireCap(r.monthlyCap(), "monthlyCap");
        Money perOrder = requireCap(r.perOrderCap(), "perOrderCap");
        if (daily != null && monthly != null && daily.isPositive() && monthly.isPositive()
                && daily.amount().compareTo(monthly.amount()) > 0) {
            throw new DomainException("The daily cap cannot be larger than the monthly cap");
        }
        // Left out means "keep what is there": a client that does not know the switch must not turn it off.
        Boolean block = r.blockWhenExceeded() == null ? blocks(pricing.listPolicies(tenant)) : r.blockWhenExceeded();
        applyPercentage(tenant, SubsidyKind.PERCENTAGE, MEAL_POLICY_NAME, "الشركة تدفع نسبة من الأصناف", meal, block);
        applyPercentage(tenant, SubsidyKind.DELIVERY_FEE_PERCENTAGE, DELIVERY_POLICY_NAME, "الشركة تدفع نسبة من التوصيل", delivery, block);
        ledger.setAllowance(tenant, new AllowancePolicy(null, monthly, daily, perOrder));
        return read();
    }

    /**
     * A percentage of zero is a real answer ("the company pays nothing here"), but a policy value has to be positive,
     * so zero switches the company-wide policy off instead of storing a zero.
     */
    private void applyPercentage(UUID tenant, SubsidyKind kind, String name, String nameAr, BigDecimal percent, boolean block) {
        SubsidyPolicy existing = pricing.listPolicies(tenant).stream()
                .filter(p -> p.scope() == PolicyScope.COMPANY && p.kind() == kind && p.active())
                .findFirst().orElse(null);
        if (percent.signum() == 0) {
            if (existing != null) pricing.deactivatePolicy(tenant, existing.id());
            return;
        }
        if (existing != null) {
            // The name carries no number any more: a policy called "20%" that pays 30 would lie to whoever reads it.
            pricing.createPolicy(tenant, new SubsidyPolicy(existing.id(), name, nameAr, existing.scope(),
                    existing.scopeRef(), existing.kind(), percent, existing.maxPerOrder(), existing.serviceType(),
                    existing.effectiveFrom(), existing.effectiveTo(), existing.days(), existing.timeFrom(), existing.timeTo(),
                    existing.minOrderValue(), block, true));
            return;
        }
        pricing.createPolicy(tenant, new SubsidyPolicy(UUID.randomUUID(), name, nameAr, PolicyScope.COMPANY, null, kind, percent,
                null, null, null, null, java.util.Set.of(), null, null, null, block, true));
    }

    /**
     * What happens when the employee's cap cuts the company's share: true refuses the order, false lets the employee
     * pay the difference. The default is to let them pay, which is what a person ordering lunch expects.
     */
    private static Boolean blocks(List<SubsidyPolicy> policies) {
        return policies.stream()
                .filter(p -> p.scope() == PolicyScope.COMPANY && p.active()
                        && (p.kind() == SubsidyKind.PERCENTAGE || p.kind() == SubsidyKind.DELIVERY_FEE_PERCENTAGE))
                .map(SubsidyPolicy::blockWhenExceeded)
                .filter(Boolean::booleanValue)
                .findFirst().orElse(false);
    }

    private static BigDecimal percent(List<SubsidyPolicy> policies, SubsidyKind kind) {
        return policies.stream()
                .filter(p -> p.scope() == PolicyScope.COMPANY && p.kind() == kind && p.active())
                .map(SubsidyPolicy::value)
                .findFirst().orElse(BigDecimal.ZERO);
    }

    private static BigDecimal requirePercent(BigDecimal value, String field) {
        if (value == null) throw new DomainException(field + " is required");
        if (value.signum() < 0 || value.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw new DomainException(field + " must be between 0 and 100");
        }
        return value;
    }

    private static Money requireCap(BigDecimal value, String field) {
        if (value == null) return null;
        if (value.signum() < 0) throw new DomainException(field + " cannot be negative");
        return Money.of(value, Money.EGP);
    }

    private static BigDecimal amount(Money money) {
        return money == null ? null : money.amount();
    }
}
