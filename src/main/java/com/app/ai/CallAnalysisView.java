package com.app.ai;

/** What the assistant understood from the caller's account of the call: CONFIRMED, REFUSED, DELAYED, CHANGED, ON_THE_WAY, DELIVERED or UNKNOWN. */
public record CallAnalysisView(String outcome, Integer etaMinutes) {}
