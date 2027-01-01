/**
 * Office stock bought from a registered supplier: tea, sugar, paper, desk supplies. One purchase is one bill from that
 * supplier, and the supplies settlement collects the bills of a period. Nothing the office boy buys with his own money
 * outside the app is recorded here: the company's rule is that those purchases are not its own.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Supplies", allowedDependencies = {"audit", "shared"})
package com.app.supplies;
