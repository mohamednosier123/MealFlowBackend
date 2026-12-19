package com.app.shared;

public class UnauthorizedException extends DomainException {
    public UnauthorizedException(String message) { super(message); }
}
