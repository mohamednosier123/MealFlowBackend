package com.app.shared;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Refuses to start when a table that carries a tenant_id is not behind row-level security, so "every table is
 * isolated" stays true by construction instead of depending on whoever adds the next module remembering to write a
 * policy. Only runs when row-level security is switched on: {@code app.rls.enabled=true}.
 */
@Component
@Order(0)
@ConditionalOnProperty(name = "app.rls.enabled", havingValue = "true")
class RlsCoverageCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RlsCoverageCheck.class);

    private final JdbcTemplate db;

    RlsCoverageCheck(JdbcTemplate db) {
        this.db = db;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> uncovered = db.queryForList("""
                select n.nspname || '.' || c.relname
                from pg_class c
                join pg_namespace n on n.oid = c.relnamespace
                where c.relkind = 'r'
                  and n.nspname in ('identity','company','vendor','pricing','ledger','ordering','notification','ai',
                                    'inventory','buffet','payment','audit','reporting','delivery','platform','office','maintenance')
                  and exists (select 1 from information_schema.columns col
                              where col.table_schema = n.nspname and col.table_name = c.relname and col.column_name = 'tenant_id')
                  and (not c.relrowsecurity or not c.relforcerowsecurity)
                order by 1
                """, String.class);
        if (!uncovered.isEmpty()) {
            throw new IllegalStateException("Row-level security is on but these tables are not covered: " + uncovered);
        }
        log.info("Row-level security covers every table that carries a tenant_id");
        // PostgreSQL exempts superusers from row-level security, so a superuser role would make the whole wall a no-op.
        Boolean superuser = db.queryForObject("select rolsuper from pg_roles where rolname = current_user", Boolean.class);
        if (Boolean.TRUE.equals(superuser)) {
            log.error("Row-level security is on but the database role {} is a SUPERUSER: PostgreSQL exempts it, so tenant isolation is NOT enforced. Connect with a non-superuser role.", db.queryForObject("select current_user", String.class));
        }
        log.info("RLS probe: tenant=[{}] bypass=[{}] employees={}",
                db.queryForObject("select current_setting('app.tenant_id', true)", String.class),
                db.queryForObject("select current_setting('app.bypass_rls', true)", String.class),
                db.queryForObject("select count(*) from company.employees", Integer.class));
    }
}
