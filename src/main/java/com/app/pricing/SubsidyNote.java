package com.app.pricing;

import com.app.shared.Money;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * One line of the subsidy explanation, as data rather than a sentence: the app words it in the reader's language.
 * policyName is the free text the company typed, so it is shown as entered and never translated.
 */
public record SubsidyNote(UUID policyId, String policyName, String scope, String kind, BigDecimal value, Money amount) {}
