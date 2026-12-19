package com.app.vendor.application;

import com.app.shared.DomainException;
import com.app.shared.Money;
import com.app.shared.NotFoundException;
import com.app.vendor.ModifierApi;
import com.app.vendor.domain.ModifierRules;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class ModifierService implements ModifierApi {

    private final JdbcTemplate db;

    ModifierService(JdbcTemplate db) { this.db = db; }

    @Override
    @Transactional(readOnly = true)
    public List<GroupView> groupsForItem(UUID tenantId, UUID itemId) {
        List<ModifierRules.Group> groups = loadGroups(tenantId, itemId);
        List<ModifierRules.Option> options = loadOptions(tenantId, itemId);
        return groups.stream().map(g -> new GroupView(g.id(), g.name(), g.multi(), g.required(), g.minSelect(), g.maxSelect(),
                options.stream().filter(o -> o.groupId().equals(g.id()))
                        .map(o -> new OptionView(o.id(), o.name(), o.priceDelta(), o.available())).toList())).toList();
    }

    @Override
    public GroupView createGroup(UUID tenantId, UUID itemId, String name, boolean multi, boolean required, int minSelect, int maxSelect) {
        if (name == null || name.isBlank()) throw new DomainException("Group name is required");
        int max = multi ? Math.max(1, maxSelect) : 1;
        int min = Math.max(0, Math.min(minSelect, max));
        if (required && min == 0) min = 1;
        UUID vendorId = db.query("select vendor_id from vendor.menu_items where tenant_id=? and id=?",
                (rs, n) -> (UUID) rs.getObject(1), tenantId, itemId).stream().findFirst()
                .orElseThrow(() -> new NotFoundException("Item not found"));
        int next = db.queryForObject("select count(*) from vendor.modifier_groups where tenant_id=? and menu_item_id=?", Integer.class, tenantId, itemId);
        UUID id = UUID.randomUUID();
        db.update("insert into vendor.modifier_groups(id,tenant_id,vendor_id,menu_item_id,name,multi,required,min_select,max_select,sort_order) values (?,?,?,?,?,?,?,?,?,?)",
                id, tenantId, vendorId, itemId, name.trim(), multi, required, min, max, next);
        return new GroupView(id, name.trim(), multi, required, min, max, List.of());
    }

    @Override
    public OptionView addOption(UUID tenantId, UUID groupId, String name, Money priceDelta) {
        if (name == null || name.isBlank()) throw new DomainException("Option name is required");
        if (priceDelta == null || priceDelta.isNegative()) throw new DomainException("Option price must be zero or more");
        Integer exists = db.queryForObject("select count(*) from vendor.modifier_groups where tenant_id=? and id=?", Integer.class, tenantId, groupId);
        if (exists == null || exists == 0) throw new NotFoundException("Option group not found");
        int next = db.queryForObject("select count(*) from vendor.modifier_options where tenant_id=? and group_id=?", Integer.class, tenantId, groupId);
        UUID id = UUID.randomUUID();
        db.update("insert into vendor.modifier_options(id,tenant_id,group_id,name,price_delta,available,sort_order) values (?,?,?,?,?,true,?)",
                id, tenantId, groupId, name.trim(), priceDelta.amount(), next);
        return new OptionView(id, name.trim(), priceDelta, true);
    }

    @Override
    public OptionView updateOption(UUID tenantId, UUID optionId, Money priceDelta, Boolean available) {
        if (priceDelta != null && priceDelta.isNegative()) throw new DomainException("Option price must be zero or more");
        int changed = db.update("update vendor.modifier_options set price_delta=coalesce(?,price_delta), available=coalesce(?,available) where tenant_id=? and id=?",
                priceDelta == null ? null : priceDelta.amount(), available, tenantId, optionId);
        if (changed == 0) throw new NotFoundException("Option not found");
        return db.queryForObject("select id,name,price_delta,available from vendor.modifier_options where tenant_id=? and id=?",
                (rs, n) -> new OptionView((UUID) rs.getObject(1), rs.getString(2), Money.of(rs.getBigDecimal(3), Money.EGP), rs.getBoolean(4)), tenantId, optionId);
    }

    @Override
    public void deleteGroup(UUID tenantId, UUID groupId) {
        if (db.update("delete from vendor.modifier_groups where tenant_id=? and id=?", tenantId, groupId) == 0) throw new NotFoundException("Option group not found");
    }

    @Override
    @Transactional(readOnly = true)
    public Resolved resolve(UUID tenantId, UUID itemId, Collection<UUID> optionIds) {
        ModifierRules.Resolved r = ModifierRules.resolve(loadGroups(tenantId, itemId), loadOptions(tenantId, itemId), optionIds);
        return new Resolved(r.priceDelta(), r.summary(), r.optionIds());
    }

    private List<ModifierRules.Group> loadGroups(UUID tenantId, UUID itemId) {
        return db.query("select id,name,multi,required,min_select,max_select from vendor.modifier_groups where tenant_id=? and menu_item_id=? order by sort_order,name",
                (rs, n) -> new ModifierRules.Group((UUID) rs.getObject(1), rs.getString(2), rs.getBoolean(3), rs.getBoolean(4), rs.getInt(5), rs.getInt(6)), tenantId, itemId);
    }

    private List<ModifierRules.Option> loadOptions(UUID tenantId, UUID itemId) {
        return db.query("select o.id,o.group_id,o.name,o.price_delta,o.available from vendor.modifier_options o join vendor.modifier_groups g on g.id=o.group_id "
                        + "where o.tenant_id=? and g.menu_item_id=? order by g.sort_order,o.sort_order,o.name",
                (rs, n) -> new ModifierRules.Option((UUID) rs.getObject(1), (UUID) rs.getObject(2), rs.getString(3),
                        Money.of(rs.getBigDecimal(4), Money.EGP), rs.getBoolean(5)), tenantId, itemId);
    }
}
