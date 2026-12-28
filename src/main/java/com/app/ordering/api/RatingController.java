package com.app.ordering.api;

import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Ratings are the only signal in the product that says whether people actually liked the food; the recommendation service
 * can then weigh a vendor's average instead of guessing from calories alone.
 */
@RestController
@RequestMapping("/api/v1")
class RatingController {
    private final JdbcTemplate db;

    RatingController(JdbcTemplate db) { this.db = db; }

    record RateRequest(@NotNull @Min(1) @Max(5) Integer foodStars, @Min(1) @Max(5) Integer deliveryStars,
                       @Size(max = 1000) String comment) {}
    record RatingView(UUID id, UUID orderId, int foodStars, Integer deliveryStars, String comment, java.time.OffsetDateTime createdAt) {}
    record VendorRatingView(UUID vendorId, double foodAverage, long count, List<RatingView> recent) {}

    /** Only the person who ordered, and only once the order has actually been delivered. */
    @PostMapping("/orders/{orderId}/rating")
    @ResponseStatus(HttpStatus.CREATED)
    RatingView rate(@PathVariable UUID orderId, @Valid @RequestBody RateRequest r, @AuthenticationPrincipal Jwt jwt) {
        UUID tenant = TenantContext.require();
        UUID userId = UUID.fromString(jwt.getSubject());
        var rows = db.query("""
            select o.id, o.vendor_id, e.id, o.status
            from ordering.orders o join company.employees e on e.tenant_id = o.tenant_id and e.user_id = ?
            where o.tenant_id = ? and o.id = ?
            """, (rs, n) -> new Object[]{ rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getString(4) }, userId, tenant, orderId);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        Object[] row = rows.get(0);
        if (!"DELIVERED".equals(row[2])) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "You can rate an order once it has been delivered");
        }
        Integer existing = db.queryForObject("select count(*) from ordering.order_ratings where order_id = ?", Integer.class, orderId);
        if (existing != null && existing > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This order has already been rated");
        }
        UUID id = UUID.randomUUID();
        db.update("insert into ordering.order_ratings(id, tenant_id, order_id, vendor_id, employee_id, food_stars, delivery_stars, comment) values (?,?,?,?,?,?,?,?)",
                id, tenant, orderId, row[0], row[1], r.foodStars(), r.deliveryStars(), r.comment());
        return db.query("select id, order_id, food_stars, delivery_stars, comment, created_at from ordering.order_ratings where id = ?",
                (rs, n) -> new RatingView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3), (Integer) rs.getObject(4), rs.getString(5),
                        rs.getObject(6, java.time.OffsetDateTime.class)), id).get(0);
    }

    /** What a vendor's average looks like, with the five newest comments. */
    @GetMapping("/vendors/{vendorId}/rating")
    VendorRatingView vendorRating(@PathVariable UUID vendorId) {
        UUID tenant = TenantContext.require();
        Double avg = db.query("select coalesce(avg(food_stars), 0) from ordering.order_ratings where tenant_id = ? and vendor_id = ?",
                rs -> rs.next() ? rs.getDouble(1) : 0.0, tenant, vendorId);
        Long count = db.queryForObject("select count(*) from ordering.order_ratings where tenant_id = ? and vendor_id = ?", Long.class, tenant, vendorId);
        List<RatingView> recent = db.query("""
            select id, order_id, food_stars, delivery_stars, comment, created_at from ordering.order_ratings
            where tenant_id = ? and vendor_id = ? order by created_at desc limit 5
            """, (rs, n) -> new RatingView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3), (Integer) rs.getObject(4), rs.getString(5),
                rs.getObject(6, java.time.OffsetDateTime.class)), tenant, vendorId);
        return new VendorRatingView(vendorId, BigDecimal.valueOf(avg == null ? 0 : avg).doubleValue(), count == null ? 0 : count, recent);
    }

    @GetMapping("/orders/{orderId}/rating")
    java.util.Optional<RatingView> orderRating(@PathVariable UUID orderId) {
        UUID tenant = TenantContext.require();
        return db.query("select id, order_id, food_stars, delivery_stars, comment, created_at from ordering.order_ratings where tenant_id = ? and order_id = ?",
                (rs, n) -> new RatingView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3), (Integer) rs.getObject(4), rs.getString(5),
                        rs.getObject(6, java.time.OffsetDateTime.class)), tenant, orderId).stream().findFirst();
    }
}
