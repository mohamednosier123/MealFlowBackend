package com.app.vendor;

import java.util.List;

public record MenuView(VendorView vendor, List<MenuCategoryView> categories) {}
