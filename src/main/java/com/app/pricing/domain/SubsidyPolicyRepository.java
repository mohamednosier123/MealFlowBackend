package com.app.pricing.domain;

import com.app.pricing.SubsidyPolicy;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SubsidyPolicyRepository {
    SubsidyPolicy save(UUID tenantId, SubsidyPolicy policy);
    Optional<SubsidyPolicy> findById(UUID tenantId, UUID id);
    List<SubsidyPolicy> findAll(UUID tenantId);
}
