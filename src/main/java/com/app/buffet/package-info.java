@ApplicationModule(displayName = "Internal Services (Buffet)", allowedDependencies = {"company", "vendor", "vendor::application", "pricing", "costallocation", "audit", "ledger", "ledger::application", "shared", "inventory", "inventory::application"})
package com.app.buffet;

import org.springframework.modulith.ApplicationModule;
