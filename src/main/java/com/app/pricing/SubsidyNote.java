package com.app.pricing;

import com.app.shared.Money;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * One line of the subsidy explanation, as data rather than a sentence: the app words it in the reader's language.
 * policyName is the company's own wording and policyNameAr its Arabic wording; the app shows the one that matches
 * its language and falls back to policyName when there is no Arabic wording.
 */
public record SubsidyNote(UUID policyId, String policyName, String policyNameAr, String scope, String kind, BigDecimal value, Money amount) {}
