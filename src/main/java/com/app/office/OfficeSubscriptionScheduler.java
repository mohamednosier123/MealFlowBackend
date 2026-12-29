package com.app.office;

import com.app.shared.TenantContext;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Raises each contract's order on its delivery day. It runs for every company in one pass: the query is made with no tenant in
 * context (the row-level-security bypass), then each contract is raised inside its own tenant, so nothing crosses companies.
 * A day the application was down is caught up later in the same month; a month is never raised twice.
 */
@Component
class OfficeSubscriptionScheduler {

    private final JdbcTemplate db;
    private final OfficeSubscriptions subscriptions;
    private final ZoneId zone;

    OfficeSubscriptionScheduler(JdbcTemplate db, OfficeSubscriptions subscriptions, @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.db = db;
        this.subscriptions = subscriptions;
        this.zone = ZoneId.of(zone);
    }

    record Due(UUID tenantId, UUID subscriptionId) {}

    @Scheduled(fixedDelayString = "${app.subscriptions.poll-ms:300000}", initialDelayString = "${app.subscriptions.initial-delay-ms:60000}")
    public void raiseDueDeliveries() {
        LocalDate today = LocalDate.now(zone);
        List<Due> due = db.query("select s.tenant_id,s.id from office.subscriptions s where s.status='ACTIVE' and s.starts_on<=? and (s.ends_on is null or s.ends_on>=?) "
                        + "and s.delivery_day<=? and not exists (select 1 from office.subscription_deliveries d where d.tenant_id=s.tenant_id and d.subscription_id=s.id and d.period_month=?) "
                        + "order by s.tenant_id",
                (rs, n) -> new Due((UUID) rs.getObject(1), (UUID) rs.getObject(2)), today, today, today.getDayOfMonth(), today.withDayOfMonth(1));
        for (Due d : due) {
            try {
                TenantContext.set(d.tenantId());
                subscriptions.raiseIfDue(d.tenantId(), d.subscriptionId(), today);
            } catch (RuntimeException ex) {
                // the next run tries again; the month's key keeps it to one delivery
            } finally {
                TenantContext.clear();
            }
        }
    }
}
