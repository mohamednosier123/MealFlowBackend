package com.app.pricing;

import com.app.shared.DomainException;

/** Error code LIMIT_EXCEEDED: only thrown for policies configured with blockWhenExceeded. */
public class LimitExceededException extends DomainException {
    public LimitExceededException(String message) { super("LIMIT_EXCEEDED: " + message); }
}
