package com.app.delivery;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Keeps the delivery pool honest: every ready order without a driver sits in the pool, one driver is offered it at a
 * time, and an offer nobody answered inside the window falls back to the pool and moves on to the next driver.
 *
 * <p>Nothing here decides who is "best": the next driver is simply the one carrying the fewest deliveries and who did
 * not just say no to this order. That is enough for a company with a handful of drivers and it never starves one.
 */
@Component
class DeliveryPoolScheduler {

    private static final Logger log = LoggerFactory.getLogger(DeliveryPoolScheduler.class);

    private final JdbcTemplate db;
    private final long offerSeconds;

    DeliveryPoolScheduler(JdbcTemplate db,
                          @org.springframework.beans.factory.annotation.Value("${app.delivery.offer-seconds:60}") long offerSeconds) {
        this.db = db;
        this.offerSeconds = offerSeconds;
    }

    @Scheduled(fixedDelayString = "${app.delivery.pool-poll-ms:10000}")
    void tick() {
        try {
            expireOffers();
            fillPool();
            offer();
        } catch (RuntimeException e) {
            log.warn("Delivery pool pass failed: {}", e.getMessage());
        }
    }

    /** An offer that ran out: the driver who did not answer is remembered, so the order does not come back to them. */
    private void expireOffers() {
        int expired = db.update("""
                update delivery_assignments set status = 'AVAILABLE', last_offered_driver = driver_user_id,
                       driver_user_id = null, offered_until = null, updated_at = now()
                where status = 'OFFERED' and offered_until < now()
                """);
        if (expired > 0) log.info("{} delivery offer(s) went back to the pool unanswered", expired);
    }

    /** A ready order from a restaurant that does not deliver goes into the pool; a restaurant that delivers keeps it. */
    private void fillPool() {
        db.update("""
                insert into delivery_assignments(id, tenant_id, order_id, status)
                select gen_random_uuid(), o.tenant_id, o.id, 'AVAILABLE'
                from ordering.orders o
                join vendor.vendors v on v.id = o.vendor_id and v.tenant_id = o.tenant_id
                where o.status = 'READY' and v.delivers = false
                  -- an order asked for a later time is not offered to a driver before that time
                  and (o.scheduled_for is null or o.scheduled_for <= now())
                  and not exists (select 1 from delivery_assignments a where a.tenant_id = o.tenant_id and a.order_id = o.id)
                """);
    }

    /** One order, one driver, one window. The order leaves the pool only when someone accepts it. */
    private void offer() {
        var pool = db.query("""
                select a.tenant_id, a.order_id from delivery_assignments a
                where a.status = 'AVAILABLE' and a.driver_user_id is null
                order by a.created_at limit 20
                """, (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)});
        for (Object[] row : pool) {
            UUID tenant = (UUID) row[0];
            UUID orderId = (UUID) row[1];
            UUID driver = nextDriver(tenant, orderId);
            if (driver == null) continue;
            int offered = db.update("""
                    update delivery_assignments set status = 'OFFERED', driver_user_id = ?, offered_until = now() + (? * interval '1 second'),
                           updated_at = now()
                    where tenant_id = ? and order_id = ? and status = 'AVAILABLE' and driver_user_id is null
                    """, driver, offerSeconds, tenant, orderId);
            if (offered > 0) log.info("Offered order {} to driver {}", orderId, driver);
        }
    }

    /** The active driver carrying the fewest live deliveries, skipping the one who just turned this order down. */
    private UUID nextDriver(UUID tenant, UUID orderId) {
        return db.query("""
                select u.id from identity.users u
                join identity.user_roles r on r.user_id = u.id and r.role = 'DRIVER'
                where u.tenant_id = ? and u.active = true
                  and u.id is distinct from (select a.last_offered_driver from delivery_assignments a
                                              where a.tenant_id = ? and a.order_id = ?)
                  and not exists (select 1 from delivery_assignments busy
                                   where busy.tenant_id = u.tenant_id and busy.driver_user_id = u.id
                                     and busy.status in ('ASSIGNED','PICKED_UP','EN_ROUTE','ARRIVED'))
                order by (select count(*) from vendor.vendor_drivers vd
                           join ordering.orders o on o.tenant_id = vd.tenant_id and o.vendor_id = vd.vendor_id
                           join company.employees e on e.id = vd.employee_id and e.user_id = u.id
                          where o.tenant_id = ? and o.id = ?) desc,
                         (select count(*) from delivery_assignments d
                           where d.tenant_id = u.tenant_id and d.driver_user_id = u.id
                             and d.created_at > now() - interval '1 day') asc, u.id
                limit 1
                """, (rs, n) -> rs.getObject(1, UUID.class), tenant, tenant, orderId, tenant, orderId).stream().findFirst().orElse(null);
    }
}
