package com.app.costallocation.application;

import com.app.costallocation.AllocationRequest;
import com.app.costallocation.AllocationResult;
import com.app.costallocation.CostAllocationApi;
import com.app.costallocation.domain.AllocationEngine;
import org.springframework.stereotype.Service;

@Service
class CostAllocationService implements CostAllocationApi {

    private final AllocationEngine engine = new AllocationEngine();

    @Override
    public AllocationResult allocate(AllocationRequest request) {
        return engine.allocate(request);
    }
}
