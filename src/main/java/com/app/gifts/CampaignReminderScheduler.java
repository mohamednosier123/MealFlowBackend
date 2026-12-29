package com.app.gifts;

import com.app.shared.TenantContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The reminder that makes the campaign happen in time: a few days before the delivery date, an administrator who still has no
 * approved price for the occasion is told to finish it. Each campaign is reminded once - the row is claimed before the message goes
 * out, so two runs can never both send it - and a failed send releases the claim so the next run tries again.
 */
@Component
class CampaignReminderScheduler {

    private final JdbcTemplate db;
    private final GiftsSupport s;
    private final TransactionTemplate tx;

    CampaignReminderScheduler(JdbcTemplate db, GiftsSupport s, TransactionTemplate tx) {
        this.db = db;
        this.s = s;
        this.tx = tx;
    }

    record Due(UUID id, UUID tenantId, UUID createdBy, String occasion, String occasionLabel, String itemName, LocalDate deliveryDate,
               int recipientCount, int quantityPerRecipient) {}

    @Scheduled(fixedDelayString = "${app.gifts.reminder-poll-ms:60000}")
    public void remindDueCampaigns() {
        List<Due> due = db.query("select id,tenant_id,created_by,occasion,occasion_label,item_name,delivery_date,recipient_count,quantity_per_recipient "
                + "from gifts.campaigns where reminder_sent_at is null and reminder_due_at is not null and reminder_due_at <= now() "
                + "and status in ('DRAFT','QUOTED') order by reminder_due_at limit 50",
                (rs, n) -> new Due((UUID) rs.getObject(1), (UUID) rs.getObject(2), (UUID) rs.getObject(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getObject(7, LocalDate.class), rs.getInt(8), rs.getInt(9)));
        for (Due d : due) {
            int claimed = db.update("update gifts.campaigns set reminder_sent_at=now(), updated_at=now() where id=? and reminder_sent_at is null and status in ('DRAFT','QUOTED')", d.id());
            if (claimed == 0) continue;
            try {
                TenantContext.set(d.tenantId());
                List<UUID> people = new ArrayList<>(s.administrators(d.tenantId()));
                if (d.createdBy() != null && !people.contains(d.createdBy())) people.add(d.createdBy());
                String occasion = d.occasionLabel() == null || d.occasionLabel().isBlank() ? d.occasion() : d.occasionLabel();
                String units = String.valueOf(GiftRules.totalQuantity(d.recipientCount(), d.quantityPerRecipient()));
                // the notification listener runs after the commit, so the message must be published inside a transaction
                tx.executeWithoutResult(status -> s.notify(d.tenantId(), people, "Gift campaign for " + occasion + " still has no approved price",
                        "حملة هدايا " + occasion + " لسه محتاجة سعر متوافق عليه",
                        d.itemName() + " x " + units + ", delivery " + d.deliveryDate(),
                        d.itemName() + " × " + units + "، التسليم " + d.deliveryDate(), "GIFT_CAMPAIGN", d.id()));
            } catch (RuntimeException e) {
                // let the next run try again rather than losing the reminder for good
                db.update("update gifts.campaigns set reminder_sent_at=null where id=?", d.id());
            } finally {
                TenantContext.clear();
            }
        }
    }
}
