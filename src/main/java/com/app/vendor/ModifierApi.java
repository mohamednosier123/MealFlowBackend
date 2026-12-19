package com.app.vendor;

import com.app.shared.Money;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Public contract for sizes, add-ons and choices on menu items. Every call takes the tenant id explicitly. */
public interface ModifierApi {

    record OptionView(UUID id, String name, Money priceDelta, boolean available) {}

    record GroupView(UUID id, String name, boolean multi, boolean required, int minSelect, int maxSelect, List<OptionView> options) {}

    record Resolved(Money priceDelta, String summary, List<UUID> optionIds) {}

    List<GroupView> groupsForItem(UUID tenantId, UUID itemId);

    GroupView createGroup(UUID tenantId, UUID itemId, String name, boolean multi, boolean required, int minSelect, int maxSelect);

    OptionView addOption(UUID tenantId, UUID groupId, String name, Money priceDelta);

    /** Null arguments are left unchanged. */
    OptionView updateOption(UUID tenantId, UUID optionId, Money priceDelta, Boolean available);

    void deleteGroup(UUID tenantId, UUID groupId);

    /** Validates the choices for an item and returns the price delta; fails with a domain error if a rule is broken. */
    Resolved resolve(UUID tenantId, UUID itemId, Collection<UUID> optionIds);
}
