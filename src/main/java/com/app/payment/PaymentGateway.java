package com.app.payment;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * One online payment provider (card processor, Fawry, InstaPay...). A real adapter implements this interface and is registered as a
 * Spring bean; the payment flow, the webhook and refunds do not change. Money is only ever marked paid by a signed webhook.
 */
interface PaymentGateway {

    record Checkout(String providerReference, String checkoutUrl) {}

    /** Upper-case provider name as used in the API: CARD, FAWRY, INSTAPAY. */
    String provider();

    /** Starts a payment at the provider and returns where the customer pays. */
    Checkout start(UUID paymentId, BigDecimal amount, String currency);

    /**
     * Asks the provider to return the money and returns the provider's own reference for that refund, or null when it
     * does not give one. Throws if the provider refuses.
     */
    String refund(String providerReference, BigDecimal amount);
}
