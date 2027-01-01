package com.app.buffet;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * A week is short, and the person who carries the money needs to know it is nearly up. Two days before the due date
 * the person who owes it and the office get one reminder each; the check for an existing notification is what keeps
 * a reminder from repeating every poll.
 */
@Component
class BuffetCashReminderScheduler {
    private static final String DUE = "BUFFET_CASH_DUE";
    private final JdbcTemplate db;
    BuffetCashReminderScheduler(JdbcTemplate db) { this.db = db; }

    @Scheduled(fixedDelayString = "${app.buffet.cash-reminder.poll-ms:1800000}")
    @Transactional
    void remindBeforeDue() {
        List<Object[]> due = db.query("""
            select r.id, r.tenant_id, r.employee_id, r.employee_pays, r.cash_due_at, s.name
            from buffet_reservations r join buffet_sessions s on s.id = r.session_id and s.tenant_id = r.tenant_id
            where r.payment_mode in ('CASH_IN_A_WEEK','CREDIT_WEEK') and r.cash_collected_at is null
              and r.status in ('CONFIRMED','DELIVERED') and r.cash_due_at is not null
              and r.cash_due_at <= now() + interval '2 days'
              and not exists (select 1 from notification.notifications n
                              where n.tenant_id = r.tenant_id and n.type = 'BUFFET_CASH_DUE'
                                and n.target_type = 'BUFFET_RESERVATION' and n.target_id = r.id::text)
            order by r.cash_due_at limit 200
            """, (rs, n) -> new Object[] {rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                rs.getBigDecimal(4), rs.getObject(5, java.time.OffsetDateTime.class), rs.getString(6)});
        for (Object[] row : due) {
            UUID reservation = (UUID) row[0], tenant = (UUID) row[1], employee = (UUID) row[2];
            java.math.BigDecimal amount = (java.math.BigDecimal) row[3];
            java.time.OffsetDateTime when = (java.time.OffsetDateTime) row[4];
            String session = (String) row[5];
            String title = "كاش البوفيه مستحق " + when.toLocalDate();
            // Notifications and employees are tenant-guarded by the database itself, and this job runs outside a request,
            // so each person's reminder is written inside that person's tenant.
            com.app.shared.TenantContext.set(tenant);
            try {
                notify(tenant, employee, title, "عليك " + amount.toPlainString() + " جنيه لبوفيه " + session
                        + "، الاستحقاق " + when.toLocalDate() + ".", reservation);
                for (UUID office : officeStaff(tenant)) {
                    notify(tenant, office, title, "على الموظف " + amount.toPlainString() + " جنيه لبوفيه " + session
                            + "، والاستحقاق " + when.toLocalDate() + ".", reservation);
                }
            } finally {
                com.app.shared.TenantContext.clear();
            }
        }
    }

    private void notify(UUID tenant, UUID employee, String title, String body, UUID reservation) {
        db.update("insert into notification.notifications(id,tenant_id,employee_id,type,title,body,target_type,target_id,created_at) values(?,?,?,?,?,?,?,?,now())",
                UUID.randomUUID(), tenant, employee, DUE, title, body, "BUFFET_RESERVATION", reservation.toString());
    }

    /** Whoever hands out the office's money watches the week too. */
    private List<UUID> officeStaff(UUID tenant) {
        return db.query("""
            select e.id from company.employees e join identity.user_roles ur on ur.user_id = e.user_id
            where e.tenant_id = ? and e.active = true and ur.role = 'OFFICE_PROVIDER'
            """, (rs, n) -> rs.getObject(1, UUID.class), tenant);
    }
}
