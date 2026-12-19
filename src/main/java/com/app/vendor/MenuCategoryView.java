package com.app.vendor;

import java.util.List;

public record MenuCategoryView(CategoryView category, List<MenuItemView> items) {}
