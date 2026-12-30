package com.app.ordering.api;

import com.app.shared.TenantContext;
import com.app.vendor.application.ItemSubsidyService;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Who pays for a catalogue item. The office boy (or the vendor who owns the catalogue) sets it, and it is applied
 * before the company's subsidy policies when an order is priced.
 */
@RestController
@RequestMapping("/api/v1")
class ItemSubsidyController {

    record FlagRequest(String subsidyOwner, BigDecimal subsidyPercent) {}

    private final ItemSubsidyService items;

    ItemSubsidyController(ItemSubsidyService items) {
        this.items = items;
    }

    @GetMapping("/menu-items/{itemId}/subsidy")
    ItemSubsidyService.Flag get(@PathVariable UUID itemId) {
        return items.get(TenantContext.require(), itemId);
    }

    @PutMapping("/menu-items/{itemId}/subsidy")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER','BUFFET_OPERATOR','OFFICE_PROVIDER','SUPER_ADMIN')")
    ItemSubsidyService.Flag set(@PathVariable UUID itemId, @RequestBody FlagRequest r) {
        return items.set(TenantContext.require(), itemId, r == null ? null : r.subsidyOwner(),
                r == null ? null : r.subsidyPercent());
    }
}
