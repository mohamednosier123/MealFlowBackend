package com.app.ordering.application;

import com.app.ordering.OrderResponseReminder;
import com.app.shared.TenantContext;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * How long a restaurant has to answer an order. Five minutes after the order reaches the kitchen it is reminded once, and
 * at ten it is cancelled with the reason on it and the employee told: an order that nobody accepted is not an order, and
 * leaving it open held the person's money and their lunch in limbo for as long as the kitchen stayed quiet.
 *
 * <p>The clock starts when the order reaches the restaurant, which for an order the person scheduled for later is that
 * scheduled time, not the moment they pressed the button.
 */
@Component
class OrderAcceptanceTimeoutScheduler {

    /** Remind the kitchen, then take the order back. */
    static final int REMIND_AFTER_MINUTES = 5;
    static final int CANCEL_AFTER_MINUTES = 10;

    private final JdbcTemplate db;
    private final OrderingService ordering;
    private final ApplicationEventPublisher events;

    OrderAcceptanceTimeoutScheduler(JdbcTemplate db, OrderingService ordering, ApplicationEventPublisher events) {
        this.db = db;
        this.ordering = ordering;
        this.events = events;
    }

    record Waiting(UUID tenantId, UUID orderId, boolean reminded, double minutesWaiting) {}

    @Scheduled(fixedDelayString = "${app.orders.acceptance-poll-ms:60000}", initialDelayString = "${app.orders.acceptance-initial-delay-ms:60000}")
    public void sweep() {
        List<Waiting> waiting = db.query("""
                select o.tenant_id, o.id, (o.vendor_reminded_at is not null) reminded,
                       extract(epoch from (now() - coalesce(o.scheduled_for, o.created_at))) / 60 minutes
                  from ordering.orders o
                 where o.status = 'SUBMITTED'
                   and coalesce(o.scheduled_for, o.created_at) <= now() - (? * interval '1 minute')
                 order by o.tenant_id
                """, (rs, n) -> new Waiting(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getBoolean(3), rs.getDouble(4)),
                REMIND_AFTER_MINUTES);
        for (Waiting w : waiting) {
            try {
                TenantContext.set(w.tenantId());
                if (w.minutesWaiting() >= CANCEL_AFTER_MINUTES) {
                    ordering.cancelUnanswered(w.tenantId(), w.orderId(), reason());
                    continue;
                }
                if (w.reminded()) continue;
                // Marked before it is sent, so a sweep that runs again a minute later does not send a second reminder.
                int marked = db.update("update ordering.orders set vendor_reminded_at = now() where tenant_id = ? and id = ? and vendor_reminded_at is null",
                        w.tenantId(), w.orderId());
                if (marked > 0) events.publishEvent(new OrderResponseReminder(w.tenantId(), w.orderId()));
            } catch (RuntimeException ex) {
                // the next run tries again; nothing here is worth stopping the sweep for
            } finally {
                TenantContext.clear();
            }
        }
    }

    /** The reason the employee reads on the cancelled order. Arabic: it is what the person sees, in their own language. */
    static String reason() {
        return "المطعم ما ردش على الطلب خلال ١٠ دقايق، فالطلب اتلغى تلقائي.";
    }
}
