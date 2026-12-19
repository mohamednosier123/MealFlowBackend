package com.app.costallocation;

/** How a shared amount (delivery fee, discount, fee, company subsidy) is split between participants. */
public enum AllocationRule { EQUAL, PROPORTIONAL_TO_VALUE, BY_QUANTITY, MANUAL }
