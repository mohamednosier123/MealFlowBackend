package com.app.delivery.application;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Who delivers the food in this company.
 *
 * VENDOR is the way the app has always worked: the restaurant delivers and keeps the delivery fee.
 * COMPANY_DRIVER means our own driver delivers, so the fee is his and the restaurant's settlement leaves it out.
 * The setting belongs to the company, and a company that never chose it stays on VENDOR.
 */
@Service
public class DeliveryModeService {

    public enum DeliveryMode { VENDOR, COMPANY_DRIVER }

    private final JdbcTemplate db;

    DeliveryModeService(JdbcTemplate db) {
        this.db = db;
    }

    public DeliveryMode mode(UUID tenantId) {
        String value = db.query("select delivery_mode from delivery.company_delivery_settings where tenant_id=?",
                (rs, n) -> rs.getString(1), tenantId).stream().findFirst().orElse(null);
        return value == null ? DeliveryMode.VENDOR : DeliveryMode.valueOf(value);
    }

    public DeliveryMode setMode(UUID tenantId, DeliveryMode mode) {
        db.update("insert into delivery.company_delivery_settings(tenant_id,delivery_mode,updated_at) values(?,?,now()) "
                + "on conflict (tenant_id) do update set delivery_mode=excluded.delivery_mode, updated_at=now()",
                tenantId, mode.name());
        return mode;
    }
}
