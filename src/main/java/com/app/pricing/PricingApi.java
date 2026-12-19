package com.app.pricing;

import java.util.List;
import java.util.UUID;

/** Public contract of the Pricing & Subsidy module. Every tenant-owned read takes the tenant id explicitly. */
public interface PricingApi {
    SubsidyPolicy createPolicy(UUID tenantId, SubsidyPolicy policy);
    List<SubsidyPolicy> listPolicies(UUID tenantId);
    void deactivatePolicy(UUID tenantId, UUID policyId);
    Quote quote(UUID tenantId, QuoteRequest request);
}
