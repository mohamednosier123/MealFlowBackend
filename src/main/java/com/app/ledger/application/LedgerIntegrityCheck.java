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
 * as an error instead of sitting there silently.
 *
 * <p>One case is not a bug: an owner that was deleted on purpose. The deletion is on record in audit_log and the
 * ledger row is immutable, so that record is what keeps the entry explainable. Those entries are counted and logged at
 * info, separately from the errors, so a real orphan cannot hide among them.
 *
 * <p>The check only reads.
 */
@Component
class LedgerIntegrityCheck {
    private static final Logger log = LoggerFactory.getLogger(LedgerIntegrityCheck.class);

    /** An owner row that is gone and was not deleted on record: an entry nobody can explain. */
    private static final String UNEXPLAINED = """
            select count(*) from ledger.ledger_entries e
             where e.tenant_id = ?
               and not exists (select 1 from ordering.orders o where o.id = e.order_id)
               and not exists (select 1 from ordering.group_orders g where g.id = e.order_id)
               and not exists (select 1 from buffet_reservations r where r.id = e.order_id)
               and not exists (select 1 from office.orders o where o.id = e.order_id)
               and not exists (select 1 from audit_log a
                                where a.tenant_id = e.tenant_id
                                  and right(a.action, 8) = '_DELETED'
                                  and a.resource_id = e.order_id::text)
            """;

    private static final String UNEXPLAINED_SAMPLE = """
            select distinct left(e.order_id::text, 8) from ledger.ledger_entries e
             where e.tenant_id = ?
               and not exists (select 1 from ordering.orders o where o.id = e.order_id)
               and not exists (select 1 from ordering.group_orders g where g.id = e.order_id)
               and not exists (select 1 from buffet_reservations r where r.id = e.order_id)
               and not exists (select 1 from office.orders o where o.id = e.order_id)
               and not exists (select 1 from audit_log a
                                where a.tenant_id = e.tenant_id
                                  and right(a.action, 8) = '_DELETED'
                                  and a.resource_id = e.order_id::text)
             limit 10
            """;

    /** An owner row that is gone, and the deletion is on record: explainable, so not an error. */
    private static final String DELETED_ON_RECORD = """
            select count(*) from ledger.ledger_entries e
             where e.tenant_id = ?
               and not exists (select 1 from ordering.orders o where o.id = e.order_id)
               and not exists (select 1 from ordering.group_orders g where g.id = e.order_id)
               and not exists (select 1 from buffet_reservations r where r.id = e.order_id)
               and not exists (select 1 from office.orders o where o.id = e.order_id)
               and exists (select 1 from audit_log a
                            where a.tenant_id = e.tenant_id
                              and right(a.action, 8) = '_DELETED'
                              and a.resource_id = e.order_id::text)
            """;

    private final JdbcTemplate db;

    LedgerIntegrityCheck(JdbcTemplate db) { this.db = db; }

    @Scheduled(initialDelayString = "${app.ledger.integrity.initial-delay-ms:120000}",
               fixedDelayString = "${app.ledger.integrity.poll-ms:3600000}")
    void check() {
        List<UUID> tenants = db.query("select id from company.companies", (rs, n) -> rs.getObject(1, UUID.class));
        for (UUID tenant : tenants) {
            TenantContext.set(tenant);
            try {
                Integer orphans = db.queryForObject(UNEXPLAINED, Integer.class, tenant);
                if (orphans != null && orphans > 0) {
                    List<String> sample = db.query(UNEXPLAINED_SAMPLE, (rs, n) -> rs.getString(1), tenant);
                    log.error("ledger integrity: {} entries in tenant {} belong to an order, shared order, buffet reservation or office order that no longer exists (sample: {})",
                            orphans, tenant, sample);
                }
                Integer deleted = db.queryForObject(DELETED_ON_RECORD, Integer.class, tenant);
                if (deleted != null && deleted > 0) {
                    log.info("ledger integrity: {} entries in tenant {} belong to an entity that was deleted with an audit record", deleted, tenant);
                }
            } catch (RuntimeException ex) {
                log.warn("ledger integrity check skipped for tenant {}: {}", tenant, ex.getMessage());
            } finally {
                TenantContext.clear();
            }
        }
    }
}
