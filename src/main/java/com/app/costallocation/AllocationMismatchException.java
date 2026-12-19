package com.app.costallocation;

import com.app.shared.DomainException;

/** Error code ALLOCATION_MISMATCH: the reconciliation invariant failed, so the surrounding transaction must roll back. */
public class AllocationMismatchException extends DomainException {
    public AllocationMismatchException(String message) { super("ALLOCATION_MISMATCH: " + message); }
}
