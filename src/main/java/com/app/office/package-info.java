/**
 * Office Services and the internal marketplace: products employees buy inside their own company, requests for products that are not
 * in stock, and the employee tab (an append-only ledger). It depends only on company, identity, audit and shared; other modules hear
 * about it through OfficeNotification.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Office Services", allowedDependencies = {"company", "identity", "audit", "shared"})
package com.app.office;
