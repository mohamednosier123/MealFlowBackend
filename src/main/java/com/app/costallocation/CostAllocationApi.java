package com.app.costallocation;

/** Public contract of the Cost Allocation module: pure computation, no persistence, no UI knowledge. */
public interface CostAllocationApi {
    AllocationResult allocate(AllocationRequest request);
}
