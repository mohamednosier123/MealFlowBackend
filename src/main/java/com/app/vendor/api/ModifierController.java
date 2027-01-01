package com.app.vendor.api;

import com.app.shared.Money;
import com.app.shared.TenantContext;
import com.app.shared.web.MoneyDto;
import com.app.vendor.ModifierApi;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Sizes, add-ons and choices. Everyone can read an item's options; only managers change them. */
@RestController
@RequestMapping("/api/v1")
class ModifierController {

    private static final String MANAGERS = "hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER')";

    record OptionResponse(UUID id, String name, MoneyDto priceDelta, boolean available) {}
    record GroupResponse(UUID id, String name, boolean multi, boolean required, int minSelect, int maxSelect, List<OptionResponse> options) {}
    record CreateGroupRequest(@NotBlank String name, boolean multi, boolean required, @Min(0) int minSelect, @Min(1) @Max(20) int maxSelect) {}
    record CreateOptionRequest(@NotBlank String name, @NotNull @PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal priceDelta) {}
    record UpdateOptionRequest(@PositiveOrZero @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal priceDelta, Boolean available) {}

    private final ModifierApi modifiers;

    ModifierController(ModifierApi modifiers) { this.modifiers = modifiers; }

    @GetMapping("/menu-items/{itemId}/options")
    List<GroupResponse> options(@PathVariable UUID itemId) {
        return modifiers.groupsForItem(TenantContext.require(), itemId).stream().map(ModifierController::group).toList();
    }

    @PostMapping("/menu-items/{itemId}/option-groups")
    @PreAuthorize(MANAGERS)
    @ResponseStatus(HttpStatus.CREATED)
    GroupResponse createGroup(@PathVariable UUID itemId, @Valid @RequestBody CreateGroupRequest r) {
        return group(modifiers.createGroup(TenantContext.require(), itemId, r.name(), r.multi(), r.required(), r.minSelect(), r.maxSelect()));
    }

    @PostMapping("/option-groups/{groupId}/options")
    @PreAuthorize(MANAGERS)
    @ResponseStatus(HttpStatus.CREATED)
    OptionResponse addOption(@PathVariable UUID groupId, @Valid @RequestBody CreateOptionRequest r) {
        return option(modifiers.addOption(TenantContext.require(), groupId, r.name(), Money.of(r.priceDelta(), Money.EGP)));
    }

    @PatchMapping("/options/{optionId}")
    @PreAuthorize(MANAGERS)
    OptionResponse updateOption(@PathVariable UUID optionId, @Valid @RequestBody UpdateOptionRequest r) {
        return option(modifiers.updateOption(TenantContext.require(), optionId, r.priceDelta() == null ? null : Money.of(r.priceDelta(), Money.EGP), r.available()));
    }

    @DeleteMapping("/option-groups/{groupId}")
    @PreAuthorize(MANAGERS)
    void deleteGroup(@PathVariable UUID groupId) {
        modifiers.deleteGroup(TenantContext.require(), groupId);
    }

    private static OptionResponse option(ModifierApi.OptionView o) {
        return new OptionResponse(o.id(), o.name(), MoneyDto.of(o.priceDelta()), o.available());
    }

    private static GroupResponse group(ModifierApi.GroupView g) {
        return new GroupResponse(g.id(), g.name(), g.multi(), g.required(), g.minSelect(), g.maxSelect(), g.options().stream().map(ModifierController::option).toList());
    }
}
