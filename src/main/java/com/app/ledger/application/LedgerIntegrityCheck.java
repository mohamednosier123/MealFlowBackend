package com.app.ledger.application;

import com.app.shared.TenantContext;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Every pound in the ledger has to belong to something: an order, a shared order, a buffet reservation or an office
 * order. When one does not, it is a bug that will show up as a number nobody can explain, so it is written to the log
 * as an error instead of sitting there silently. The check only reads.
 */
@Component
class LedgerIntegrityCheck {
    private static final Logger log = LoggerFactory.getLogger(LedgerIntegrityCheck.class);
    private final JdbcTemplate db;

    LedgerIntegrityCheck(JdbcTemplate db) { this.db = db; }

    @Scheduled(initialDelayString = "${app.ledger.integrity.initial-delay-ms:120000}",
               fixedDelayString = "${app.ledger.integrity.poll-ms:3600000}")
    void check() {
        List<UUID> tenants = db.query("select id from company.companies", (rs, n) -> rs.getObject(1, UUID.class));
        for (UUID tenant : tenants) {
            TenantContext.set(tenant);
            try {
                Integer orphans = db.queryForObject("""
                        select count(*) from ledger.ledger_entries e
                         where e.tenant_id=?
                           and not exists (select 1 from ordering.orders o where o.id=e.order_id)
                           and not exists (select 1 from ordering.group_orders g where g.id=e.order_id)
                           and not exists (select 1 from buffet_reservations r where r.id=e.order_id)
                           and not exists (select 1 from office.orders o where o.id=e.order_id)
                        """, Integer.class, tenant);
                if (orphans != null && orphans > 0) {
                    List<String> sample = db.query("""
                            select distinct left(e.order_id::text,8) from ledger.ledger_entries e
                             where e.tenant_id=?
                               and not exists (select 1 from ordering.orders o where o.id=e.order_id)
                               and not exists (select 1 from ordering.group_orders g where g.id=e.order_id)
                               and not exists (select 1 from buffet_reservations r where r.id=e.order_id)
                               and not exists (select 1 from office.orders o where o.id=e.order_id)
                             limit 10
                            """, (rs, n) -> rs.getString(1), tenant);
                    log.error("ledger integrity: {} entries in tenant {} belong to an order, shared order, buffet reservation or office order that no longer exists (sample: {})",
                            orphans, tenant, sample);
                }
            } catch (RuntimeException ex) {
                log.warn("ledger integrity check skipped for tenant {}: {}", tenant, ex.getMessage());
            } finally {
                TenantContext.clear();
            }
        }
    }
}
