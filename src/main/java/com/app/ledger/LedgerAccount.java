package com.app.ledger;

/**
 * Sign convention: debit positive, credit negative; every transaction sums to zero.
 * EMPLOYEE_RECEIVABLE: what an employee owes (negative = the company owes the employee a refund).
 * COMPANY_SUBSIDY_EXPENSE: what the company contributed. VENDOR_PAYABLE: owed to vendors (a credit, so negative).
 * CASH_ON_HAND: cash held by a collector (employee id on the entry). PAYMENT_CLEARING: online payments in transit.
 */
public enum LedgerAccount { EMPLOYEE_RECEIVABLE, COMPANY_SUBSIDY_EXPENSE, /** Catering the company paid for: not an allowance, so it never touches a wallet. */ CATERING_EXPENSE, VENDOR_PAYABLE, CASH_ON_HAND, PAYMENT_CLEARING }
