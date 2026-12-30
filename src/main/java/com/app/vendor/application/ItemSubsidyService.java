package com.app.vendor.application;

import com.app.shared.DomainException;
import com.app.shared.NotFoundException;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * The flag on a catalogue item that says who pays for it. It is read when an order is priced and it outranks the
 * company's subsidy policies, so the office boy can mark an item as the company's, the employee's, or a share.
 */
@Service
public class ItemSubsidyService {

    public record Flag(String owner, BigDecimal percent) {}

    private final JdbcTemplate db;

    ItemSubsidyService(JdbcTemplate db) {
        this.db = db;
    }

    /** itemId -> flag, for the items in one order. Items without a flag are simply absent. */
    public Map<String, com.app.pricing.ItemSubsidyFlag> flagsFor(UUID tenantId, java.util.Collection<String> itemIds) {
        Map<String, com.app.pricing.ItemSubsidyFlag> out = new HashMap<>();
        if (itemIds == null || itemIds.isEmpty()) return out;
        String in = String.join(",", itemIds.stream().map(x -> "?").toList());
        Object[] args = new Object[itemIds.size() + 1];
        args[0] = tenantId;
        int i = 1;
        for (String id : itemIds) args[i++] = UUID.fromString(id);
        db.query("select id, subsidy_owner, subsidy_percent from vendor.menu_items where tenant_id=? and id in (" + in + ") "
                + "and subsidy_owner is not null",
                rs -> {
                    String owner = rs.getString("subsidy_owner");
                    BigDecimal percent = rs.getBigDecimal("subsidy_percent");
                    out.put(rs.getObject("id", UUID.class).toString(),
                            new com.app.pricing.ItemSubsidyFlag(com.app.pricing.ItemSubsidyFlag.Owner.valueOf(owner), percent));
                }, args);
        return out;
    }

    public Flag get(UUID tenantId, UUID itemId) {
        return db.query("select subsidy_owner, subsidy_percent from vendor.menu_items where tenant_id=? and id=?",
                (rs, n) -> new Flag(rs.getString(1), rs.getBigDecimal(2)), tenantId, itemId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Item not found"));
    }

    public Flag set(UUID tenantId, UUID itemId, String owner, BigDecimal percent) {
        String value = owner == null ? null : owner.trim().toUpperCase();
        if (value != null && !value.equals("COMPANY") && !value.equals("EMPLOYEE") && !value.equals("PARTIAL")) {
            throw new DomainException("subsidyOwner must be COMPANY, EMPLOYEE or PARTIAL");
        }
        if ("PARTIAL".equals(value) && (percent == null || percent.signum() <= 0 || percent.compareTo(BigDecimal.valueOf(100)) > 0)) {
            throw new DomainException("A partial item needs a percentage between 0 and 100");
        }
        if (!"PARTIAL".equals(value)) percent = null;
        int rows = db.update("update vendor.menu_items set subsidy_owner=?, subsidy_percent=? where tenant_id=? and id=?",
                value, percent, tenantId, itemId);
        if (rows == 0) throw new NotFoundException("Item not found");
        return new Flag(value, percent);
    }
}
