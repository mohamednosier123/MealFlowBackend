package com.app.payment;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.stereotype.Component;

/** The configured gateways. Empty when no provider is set up, in which case online payments stay "requires provider configuration". */
@Component
class PaymentGateways {
    private final List<PaymentGateway> gateways;

    PaymentGateways(List<PaymentGateway> gateways) { this.gateways = gateways; }

    Optional<PaymentGateway> find(String provider) {
        String p = provider == null ? "" : provider.toUpperCase(Locale.ROOT);
        return gateways.stream().filter(g -> g.provider().equals(p)).findFirst();
    }
}
