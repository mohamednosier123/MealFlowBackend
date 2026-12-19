package com.app.payment;

import com.app.ledger.LedgerApi;
import com.app.ledger.PaymentChannel;
import com.app.shared.Money;
import com.app.shared.TenantContext;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Where a payment provider tells us a payment succeeded or failed. Open to the internet by design, so it trusts nothing but the signature:
 * the body must carry a valid HMAC (X-Signature) made with app.payments.webhook-secret, each event id is processed once, and the amount
 * credited is the one we stored when the payment was started, never a number from the request.
 * Body: {"eventId":"...","type":"payment.succeeded"|"payment.failed","paymentId":"uuid","reason":"optional"}
 */
@RestController
@RequestMapping("/api/v1/payments/webhooks")
class PaymentWebhookController {

    private final JdbcTemplate db;
    private final LedgerApi ledger;
    private final com.app.audit.AuditService audit;
    private final ObjectMapper mapper;
    private final String secret;

    PaymentWebhookController(JdbcTemplate db, LedgerApi ledger, com.app.audit.AuditService audit, ObjectMapper mapper,
                             @Value("${app.payments.webhook-secret:}") String secret) {
        this.db = db;
        this.ledger = ledger;
        this.audit = audit;
        this.mapper = mapper;
        this.secret = secret;
    }

    @PostMapping("/{provider}")
    @Transactional
    ResponseEntity<Map<String, String>> receive(@PathVariable String provider, @RequestHeader(value = "X-Signature", required = false) String signature,
                                                @RequestBody byte[] body) {
        if (secret == null || secret.isBlank()) return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("status", "webhook not configured"));
        if (!WebhookSignature.valid(secret, body, signature)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("status", "bad signature"));

        JsonNode json;
        UUID paymentId;
        String eventId, type;
        try {
            json = mapper.readTree(body);
            eventId = json.path("eventId").asString("");
            type = json.path("type").asString("");
            paymentId = UUID.fromString(json.path("paymentId").asString(""));
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "malformed event"));
        }
        if (eventId.isBlank() || eventId.length() > 180) return ResponseEntity.badRequest().body(Map.of("status", "malformed event"));
        String providerName = provider.toUpperCase(Locale.ROOT);

        var intents = db.query("select tenant_id,employee_id,order_id,amount,status from payment_intents where id=? and provider=? for update",
                (rs, n) -> new Object[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getObject(3, UUID.class), rs.getBigDecimal(4), rs.getString(5)},
                paymentId, providerName);
        if (intents.isEmpty()) return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("status", "unknown payment"));
        int fresh = db.update("insert into payment_webhook_events(event_id,provider) values (?,?) on conflict do nothing", eventId, providerName);
        if (fresh == 0) return ResponseEntity.ok(Map.of("status", "duplicate"));

        Object[] row = intents.get(0);
        UUID tenant = (UUID) row[0], employee = (UUID) row[1], orderId = (UUID) row[2];
        BigDecimal amount = (BigDecimal) row[3];
        String status = (String) row[4];
        if (!"PENDING_PROVIDER".equals(status)) return ResponseEntity.ok(Map.of("status", "ignored: payment is " + status));

        TenantContext.set(tenant);
        try {
            if ("payment.succeeded".equals(type)) {
                db.query("select id from ordering.orders where tenant_id=? and id=? for update", (rs, n) -> rs.getObject(1, UUID.class), tenant, orderId);
                var posted = ledger.postPayment(tenant, employee, orderId, Money.of(amount, Money.EGP), PaymentChannel.ONLINE, null, employee, "payment:" + paymentId);
                db.update("update payment_intents set status='PAID',ledger_transaction_id=?,settled_at=now(),updated_at=now() where tenant_id=? and id=?", posted.transactionId(), tenant, paymentId);
                BigDecimal settled = db.queryForObject("select coalesce(sum(amount),0) from payment_intents where tenant_id=? and order_id=? and status='PAID'", BigDecimal.class, tenant, orderId);
                BigDecimal due = db.queryForObject("select employee_pays from ordering.orders where tenant_id=? and id=?", BigDecimal.class, tenant, orderId);
                db.update("update ordering.orders set payment_status=?,version=version+1 where tenant_id=? and id=?", settled.compareTo(due) >= 0 ? "PAID" : "PARTIALLY_PAID", tenant, orderId);
                audit.record(employee, "PAYMENT_SETTLED_BY_WEBHOOK", "PAYMENT_INTENT", paymentId.toString(), "{\"provider\":\"" + providerName + "\"}");
                return ResponseEntity.ok(Map.of("status", "paid"));
            }
            if ("payment.failed".equals(type)) {
                String reason = json.path("reason").asString("Payment failed at the provider");
                db.update("update payment_intents set status='FAILED',failure_reason=?,updated_at=now() where tenant_id=? and id=?", reason.length() > 480 ? reason.substring(0, 480) : reason, tenant, paymentId);
                audit.record(employee, "PAYMENT_FAILED_BY_WEBHOOK", "PAYMENT_INTENT", paymentId.toString(), "{\"provider\":\"" + providerName + "\"}");
                return ResponseEntity.ok(Map.of("status", "failed"));
            }
            return ResponseEntity.ok(Map.of("status", "ignored: event type " + type));
        } finally {
            TenantContext.clear();
        }
    }
}
