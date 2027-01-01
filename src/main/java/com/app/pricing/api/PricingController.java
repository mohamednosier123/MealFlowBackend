package com.app.pricing.api;

import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.ledger.LedgerApi;
import com.app.ledger.RemainingAllowance;
import com.app.pricing.EmployeeLimits;
import com.app.pricing.LineQuote;
import com.app.pricing.PolicyScope;
import com.app.pricing.PricingApi;
import com.app.pricing.Quote;
import com.app.pricing.QuoteLine;
import com.app.pricing.QuoteRequest;
import com.app.pricing.ServiceType;
import com.app.pricing.SubsidyKind;
import com.app.pricing.SubsidyPolicy;
import com.app.shared.Money;
import com.app.shared.TenantContext;
import com.app.shared.web.MoneyDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class PricingController {

    record CreatePolicyRequest(@NotBlank String name, String nameAr, @NotNull PolicyScope scope, String scopeRef, @NotNull SubsidyKind kind,
                               @NotNull @Positive BigDecimal value, @PositiveOrZero BigDecimal maxPerOrder, ServiceType serviceType,
                               Instant effectiveFrom, Instant effectiveTo, Set<DayOfWeek> days, LocalTime timeFrom, LocalTime timeTo,
                               @PositiveOrZero BigDecimal minOrderValue, boolean blockWhenExceeded) {}

    record LineRequest(@NotBlank String lineId, @NotNull ServiceType serviceType, String itemId, String categoryId,
                       String serviceId, @NotNull @PositiveOrZero BigDecimal total) {}

    record QuoteBody(@NotEmpty List<@Valid LineRequest> lines, @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal deliveryFee) {}

    record LineResponse(String lineId, MoneyDto total, MoneyDto subsidy, MoneyDto employeePays, UUID policyId) {}

    record QuoteResponse(List<LineResponse> lines, MoneyDto itemsTotal, MoneyDto deliveryFee, MoneyDto deliverySubsidy,
                         MoneyDto totalSubsidy, MoneyDto employeePays, List<NoteView> notes) {}

    private final PricingApi pricing;
    private final CompanyApi company;
    private final LedgerApi ledger;
    private final ZoneId zone;

    PricingController(PricingApi pricing, CompanyApi company, LedgerApi ledger, @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.pricing = pricing;
        this.company = company;
        this.ledger = ledger;
        this.zone = ZoneId.of(zone);
    }

    @PostMapping("/subsidy-policies")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    SubsidyPolicy createPolicy(@Valid @RequestBody CreatePolicyRequest r) {
        SubsidyPolicy policy = new SubsidyPolicy(UUID.randomUUID(), r.name(), r.nameAr(), r.scope(), r.scopeRef(), r.kind(), r.value(),
                r.maxPerOrder() == null ? null : Money.of(r.maxPerOrder(), Money.EGP), r.serviceType(), r.effectiveFrom(),
                r.effectiveTo(), r.days(), r.timeFrom(), r.timeTo(),
                r.minOrderValue() == null ? null : Money.of(r.minOrderValue(), Money.EGP), r.blockWhenExceeded(), true);
        return pricing.createPolicy(TenantContext.require(), policy);
    }

    @GetMapping("/subsidy-policies")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    List<SubsidyPolicy> listPolicies() {
        // The delivery fee is not subsidised any more, so a delivery policy is not a setting: listing one reads as a knob
        // that does something. It is filtered here as well as switched off in the data, because an old row outlives a
        // deployment and the screen must be clean either way.
        return pricing.listPolicies(TenantContext.require()).stream()
                .filter(p -> p.kind() != com.app.pricing.SubsidyKind.DELIVERY_FEE_PERCENTAGE)
                .toList();
    }

    @DeleteMapping("/subsidy-policies/{id}")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deactivatePolicy(@PathVariable UUID id) {
        pricing.deactivatePolicy(TenantContext.require(), id);
    }

    /** Exact price and subsidy preview for the signed-in employee, limited by what the company may still contribute for them. */
    @PostMapping("/quotes")
    QuoteResponse quote(@Valid @RequestBody QuoteBody body, @AuthenticationPrincipal Jwt jwt) {
        UUID tenantId = TenantContext.require();
        ZonedDateTime now = ZonedDateTime.now(zone);
        EmployeeView employee = company.findEmployeeByUser(tenantId, UUID.fromString(jwt.getSubject())).orElse(null);
        String departmentId = employee == null || employee.departmentId() == null ? null : employee.departmentId().toString();
        EmployeeLimits limits = EmployeeLimits.none();
        if (employee != null) {
            RemainingAllowance r = ledger.remainingAllowance(tenantId, employee.id(), now);
            limits = new EmployeeLimits(r.perOrderCap(), r.daily(), r.monthly());
        }
        List<QuoteLine> lines = body.lines().stream()
                .map(l -> new QuoteLine(l.lineId(), l.serviceType(), l.itemId(), l.categoryId(), l.serviceId(), Money.of(l.total(), Money.EGP)))
                .toList();
        Money delivery = Money.of(body.deliveryFee() == null ? BigDecimal.ZERO : body.deliveryFee(), Money.EGP);
        Quote q = pricing.quote(tenantId, new QuoteRequest(Money.EGP, departmentId, now, lines, delivery, limits));
        return new QuoteResponse(
                q.lines().stream().map(PricingController::line).toList(), MoneyDto.of(q.itemsTotal()), MoneyDto.of(q.deliveryFee()),
                MoneyDto.of(q.deliverySubsidy()), MoneyDto.of(q.totalSubsidy()), MoneyDto.of(q.employeePays()),
                q.notes().stream().map(n -> new NoteView(n.policyId(), n.policyName(), n.policyNameAr(), n.scope(), n.kind(), n.value(), MoneyDto.of(n.amount()))).toList());
    }

    record NoteView(java.util.UUID policyId, String policyName, String policyNameAr, String scope, String kind, java.math.BigDecimal value, MoneyDto amount) {}

    private static LineResponse line(LineQuote l) {
        return new LineResponse(l.lineId(), MoneyDto.of(l.total()), MoneyDto.of(l.subsidy()), MoneyDto.of(l.employeePays()), l.policyId());
    }
}
