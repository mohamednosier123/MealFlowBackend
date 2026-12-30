package com.app.ledger.application;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * How the company settles an employee's share of an order.
 *
 * CREDIT is the way the app has always worked: the employee's share is booked on his account and settled later.
 * PREPAID means he can only order with money he already has on his wallet, so the company never carries a balance for him.
 * The setting belongs to the company, not to one person, and the default is CREDIT so an existing company is unchanged.
 */
@Service
public class PaymentModeService {

    public enum PaymentMode { CREDIT, PREPAID }

    private final JdbcTemplate db;

    PaymentModeService(JdbcTemplate db) {
        this.db = db;
    }

    public PaymentMode mode(UUID tenantId) {
        String value = db.query("select payment_mode from ledger.company_payment_settings where tenant_id=?",
                (rs, n) -> rs.getString(1), tenantId).stream().findFirst().orElse(null);
        return value == null ? PaymentMode.CREDIT : PaymentMode.valueOf(value);
    }

    public PaymentMode setMode(UUID tenantId, PaymentMode mode) {
        db.update("insert into ledger.company_payment_settings(tenant_id,payment_mode,updated_at) values(?,?,now()) "
                + "on conflict (tenant_id) do update set payment_mode=excluded.payment_mode, updated_at=now()",
                tenantId, mode.name());
        return mode;
    }
}
