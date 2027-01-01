package com.app.ledger.api;

import com.app.company.CompanyApi;
import com.app.company.EmployeeView;
import com.app.ledger.AllowancePolicy;
import com.app.ledger.LedgerAccount;
import com.app.ledger.LedgerApi;
import com.app.ledger.LedgerEntryView;
import com.app.ledger.WalletView;
import com.app.shared.Money;
import com.app.shared.NotFoundException;
import com.app.shared.TenantContext;
import com.app.shared.web.MoneyDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class LedgerController {

    record WalletResponse(MoneyDto totalSpending, MoneyDto amountPaid, MoneyDto outstanding, MoneyDto companyContributions,
                          MoneyDto monthlyAllowance, MoneyDto remainingMonthlyAllowance, MoneyDto remainingDailyAllowance,
                          MoneyDto ordersOwed, MoneyDto buffetOwed, MoneyDto groupOwed, MoneyDto settled,
                          MoneyDto ordersLedgerTotal, MoneyDto ordersPaidCash, MoneyDto otherOwed, MoneyDto officeOwed,
                          String paymentMode) {}

    /** The company's payment mode, and the only two values it can take. */
    record PaymentModeRequest(String paymentMode) {}

    /**
     * One line of the employee's own ledger. {@code account} says which account the line touched, and {@code type} is
     * what the app labels it with: the allowance a meal used is its own kind of line, because it is not a debt — the
     * company paid that part — and showing it as an order charge would read like money the employee still owes.
     */
    record EntryResponse(UUID transactionId, String type, String account, UUID orderId, MoneyDto amount, String memo,
                         Instant createdAt) {}

    record AllowanceRequest(@PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal monthlyAmount, @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal dailyAmount, @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal perOrderCap) {}

    private final LedgerApi ledger;
    private final CompanyApi company;
    private final com.app.ledger.application.PaymentModeService paymentModes;
    private final ZoneId zone;

    LedgerController(LedgerApi ledger, CompanyApi company, com.app.ledger.application.PaymentModeService paymentModes,
                     @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.ledger = ledger;
        this.company = company;
        this.paymentModes = paymentModes;
        this.zone = ZoneId.of(zone);
    }

    /**
     * The signed-in person's wallet. A kitchen, a finance desk, a buffet operator or a coordinator is on the payroll but
     * does not order food, so their wallet carries no allowance: the app opens on their own work, not on money they
     * will never spend. Everyone else sees the allowance exactly as the company set it.
     */
    @GetMapping("/me/wallet")
    WalletResponse myWallet(@AuthenticationPrincipal Jwt jwt, org.springframework.security.core.Authentication auth) {
        UUID employeeId = currentEmployee(jwt).id();
        WalletResponse w = wallet(employeeId);
        boolean orders = auth.getAuthorities().stream().anyMatch(a -> "ROLE_EMPLOYEE".equals(a.getAuthority()));
        return orders ? w : new WalletResponse(w.totalSpending(), w.amountPaid(), w.outstanding(), w.companyContributions(),
                null, null, null, w.ordersOwed(), w.buffetOwed(), w.groupOwed(), w.settled(), w.ordersLedgerTotal(), w.ordersPaidCash(),
                w.otherOwed(), w.officeOwed(), w.paymentMode());
    }

    @GetMapping("/me/ledger")
    List<EntryResponse> myLedger(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size) {
        return ledger.history(TenantContext.require(), currentEmployee(jwt).id(), Math.max(page, 0), Math.min(Math.max(size, 1), 100))
                .stream().map(LedgerController::entry).toList();
    }

    @GetMapping("/employees/{employeeId}/wallet")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','FINANCE_ADMIN')")
    WalletResponse employeeWallet(@PathVariable UUID employeeId) {
        return wallet(requireEmployeeInTenant(employeeId));
    }

    /** Credit (on account, the default) or prepaid (only from money already on the wallet). Readable by everyone. */
    @GetMapping("/company/payment-mode")
    java.util.Map<String, String> paymentMode() {
        return java.util.Map.of("paymentMode", paymentModes.mode(TenantContext.require()).name());
    }

    @PutMapping("/company/payment-mode")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','FINANCE_ADMIN')")
    java.util.Map<String, String> setPaymentMode(@RequestBody PaymentModeRequest r) {
        String value = r == null || r.paymentMode() == null ? "" : r.paymentMode().trim().toUpperCase();
        if (!value.equals("CREDIT") && !value.equals("PREPAID")) {
            throw new IllegalArgumentException("paymentMode must be CREDIT or PREPAID");
        }
        return java.util.Map.of("paymentMode",
                paymentModes.setMode(TenantContext.require(),
                        com.app.ledger.application.PaymentModeService.PaymentMode.valueOf(value)).name());
    }

    @PutMapping("/allowances/company")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    void setCompanyAllowance(@Valid @RequestBody AllowanceRequest r) {
        ledger.setAllowance(TenantContext.require(), policy(null, r));
    }

    @PutMapping("/allowances/employees/{employeeId}")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    void setEmployeeAllowance(@PathVariable UUID employeeId, @Valid @RequestBody AllowanceRequest r) {
        ledger.setAllowance(TenantContext.require(), policy(requireEmployeeInTenant(employeeId), r));
    }

    // ---- helpers ----

    private EmployeeView currentEmployee(Jwt jwt) {
        return company.findEmployeeByUser(TenantContext.require(), UUID.fromString(jwt.getSubject()))
                .orElseThrow(() -> new NotFoundException("Employee profile not found"));
    }

    /** Tenant isolation: an id from the URL is only usable if it belongs to the caller's own company. */
    private UUID requireEmployeeInTenant(UUID employeeId) {
        return company.findEmployee(TenantContext.require(), employeeId)
                .orElseThrow(() -> new NotFoundException("Employee not found")).id();
    }

    private WalletResponse wallet(UUID employeeId) {
        WalletView w = ledger.wallet(TenantContext.require(), employeeId, ZonedDateTime.now(zone));
        return new WalletResponse(MoneyDto.of(w.totalSpending()), MoneyDto.of(w.amountPaid()), MoneyDto.of(w.outstanding()),
                MoneyDto.of(w.companyContributions()), MoneyDto.of(w.monthlyAllowance()),
                MoneyDto.of(w.remainingMonthlyAllowance()), MoneyDto.of(w.remainingDailyAllowance()),
                MoneyDto.of(w.ordersOwed()), MoneyDto.of(w.buffetOwed()), MoneyDto.of(w.groupOwed()), MoneyDto.of(w.settled()),
                MoneyDto.of(w.ordersLedgerTotal()), MoneyDto.of(w.ordersPaidCash()), MoneyDto.of(w.otherOwed()),
                MoneyDto.of(w.officeOwed()), paymentModes.mode(TenantContext.require()).name());
    }

    private static EntryResponse entry(LedgerEntryView e) {
        String type = e.account() == LedgerAccount.COMPANY_SUBSIDY_EXPENSE ? "ALLOWANCE_APPLIED" : e.type().name();
        return new EntryResponse(e.transactionId(), type, e.account().name(), e.orderId(), MoneyDto.of(e.amount()), e.memo(), e.createdAt());
    }

    private static AllowancePolicy policy(UUID employeeId, AllowanceRequest r) {
        return new AllowancePolicy(employeeId, money(r.monthlyAmount()), money(r.dailyAmount()), money(r.perOrderCap()));
    }

    private static Money money(BigDecimal v) { return v == null ? null : Money.of(v, Money.EGP); }
}
