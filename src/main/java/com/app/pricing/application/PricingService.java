package com.app.pricing.application;

import com.app.pricing.PricingApi;
import com.app.pricing.Quote;
import com.app.pricing.QuoteRequest;
import com.app.pricing.SubsidyPolicy;
import com.app.pricing.domain.SubsidyEngine;
import com.app.pricing.domain.SubsidyPolicyRepository;
import com.app.shared.NotFoundException;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class PricingService implements PricingApi {

    private final SubsidyPolicyRepository policies;
    private final SubsidyEngine engine = new SubsidyEngine();

    PricingService(SubsidyPolicyRepository policies) { this.policies = policies; }

    @Override
    public SubsidyPolicy createPolicy(UUID tenantId, SubsidyPolicy policy) {
        return policies.save(tenantId, policy);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubsidyPolicy> listPolicies(UUID tenantId) {
        return policies.findAll(tenantId);
    }

    @Override
    public void deactivatePolicy(UUID tenantId, UUID policyId) {
        SubsidyPolicy p = policies.findById(tenantId, policyId).orElseThrow(() -> new NotFoundException("Policy not found"));
        policies.save(tenantId, p.withActive(false));
    }

    @Override
    @Transactional(readOnly = true)
    public Quote quote(UUID tenantId, QuoteRequest request) {
        return engine.quote(request, policies.findAll(tenantId));
    }
}
