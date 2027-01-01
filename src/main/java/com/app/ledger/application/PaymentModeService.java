package com.app.ledger.application;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * How the company settles an employee's share of an order.
 *
 * DEFERRED is the default: the employee's share is booked on his account and settled at the end of the week or month.
 * CASH means he paid the vendor at the counter, so nothing is booked against him.
 * The setting belongs to the company, not to one person, and the default is CREDIT so an existing company is unchanged.
 */
@Service
public class PaymentModeService {

    public enum PaymentMode { CASH, DEFERRED }

    private final JdbcTemplate db;

    PaymentModeService(JdbcTemplate db) {
        this.db = db;
    }

    public PaymentMode mode(UUID tenantId) {
        String value = db.query("select payment_mode from ledger.company_payment_settings where tenant_id=?",
                (rs, n) -> rs.getString(1), tenantId).stream().findFirst().orElse(null);
        return value == null ? PaymentMode.DEFERRED : PaymentMode.valueOf(value);
    }

    public PaymentMode setMode(UUID tenantId, PaymentMode mode) {
        db.update("insert into ledger.company_payment_settings(tenant_id,payment_mode,updated_at) values(?,?,now()) "
                + "on conflict (tenant_id) do update set payment_mode=excluded.payment_mode, updated_at=now()",
                tenantId, mode.name());
        return mode;
    }
}
