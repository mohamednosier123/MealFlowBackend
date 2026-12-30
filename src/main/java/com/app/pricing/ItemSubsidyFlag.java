package com.app.pricing;

import com.app.shared.DomainException;

/**
 * What the catalogue says about who pays for one item. It outranks every subsidy policy: an item marked as the
 * employee's is never subsidised, an item marked as the company's is always fully covered, and a partial item is
 * covered by exactly its percentage. A null flag means the item follows the company's policies, which is the way
 * every existing item behaves.
 */
public record ItemSubsidyFlag(Owner owner, java.math.BigDecimal percent) {

    public enum Owner { COMPANY, EMPLOYEE, PARTIAL }

    public ItemSubsidyFlag {
        if (owner == null) throw new DomainException("Item subsidy owner is required");
        if (owner == Owner.PARTIAL) {
            if (percent == null || percent.signum() <= 0 || percent.compareTo(java.math.BigDecimal.valueOf(100)) > 0) {
                throw new DomainException("A partial item needs a percentage between 0 and 100");
            }
        } else {
            percent = null;
        }
    }
}
