@ApplicationModule(displayName = "Internal Services (Buffet)", allowedDependencies = {"company", "vendor", "vendor::application", "pricing", "costallocation", "audit", "ledger", "shared", "inventory", "inventory::application"})
package com.app.buffet;

import org.springframework.modulith.ApplicationModule;
