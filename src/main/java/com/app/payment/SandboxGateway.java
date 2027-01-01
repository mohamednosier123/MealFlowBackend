package com.app.payment;

import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * A pretend provider for development and demos (app.payments.sandbox.enabled=true): it needs no account, "starts" a payment with a
 * fake reference and accepts every refund. The real money flow is still driven by the signed webhook, so the whole path can be exercised.
 */
@Component
@ConditionalOnProperty(name = "app.payments.sandbox.enabled", havingValue = "true")
class SandboxGateway implements PaymentGateway {
    private final String provider;

    SandboxGateway() { this("CARD"); }

    SandboxGateway(String provider) { this.provider = provider; }

    @Override public String provider() { return provider; }

    @Override
    public Checkout start(UUID paymentId, BigDecimal amount, String currency) {
        return new Checkout("sbx_" + paymentId, "https://sandbox.invalid/pay/" + paymentId);
    }

    @Override public String refund(String providerReference, BigDecimal amount) { return null; }   // the sandbox answers without a reference
}

@Component
@ConditionalOnProperty(name = "app.payments.sandbox.enabled", havingValue = "true")
class SandboxFawry extends SandboxGateway { SandboxFawry() { super("FAWRY"); } }

@Component
@ConditionalOnProperty(name = "app.payments.sandbox.enabled", havingValue = "true")
class SandboxInstaPay extends SandboxGateway { SandboxInstaPay() { super("INSTAPAY"); } }
