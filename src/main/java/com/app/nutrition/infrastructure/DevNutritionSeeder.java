package com.app.nutrition.infrastructure;

import com.app.company.DemoTenantSeeded;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Nutrition for the demo menu, local development only. Without this the dietary filter and the allergen warnings have nothing
 * to act on: every item came back with no tags and no allergens, so the feature could not be seen or tested.
 * Rows are inserted only when missing, so an administrator's own values are never overwritten.
 */
@Component
@Profile("dev")
class DevNutritionSeeder {

    private record Food(String name, int kcal, String serving, String[] tags, String[] allergens) {}

    private static final List<Food> FOODS = List.of(
            new Food("فول مدمس", 320, "طبق", new String[]{"vegetarian", "vegan", "high-fiber"}, new String[]{}),
            new Food("طعمية", 280, "5 قطع", new String[]{"vegetarian", "vegan"}, new String[]{"gluten"}),
            new Food("بيض وجبنة", 410, "طبق", new String[]{"vegetarian"}, new String[]{"egg", "dairy"}),
            new Food("طبق جبنة", 380, "طبق", new String[]{"vegetarian"}, new String[]{"dairy"}),
            new Food("بطاطس", 350, "طبق", new String[]{"vegetarian", "vegan"}, new String[]{}),
            new Food("شاي", 60, "كوب", new String[]{"vegetarian", "vegan"}, new String[]{}),
            new Food("عصير برتقال", 120, "كوب", new String[]{"vegetarian", "vegan"}, new String[]{}),
            new Food("إسبريسو", 5, "كوب", new String[]{"vegetarian", "vegan"}, new String[]{}),
            new Food("كابتشينو", 150, "كوب", new String[]{"vegetarian"}, new String[]{"dairy"}),
            new Food("لاتيه", 190, "كوب", new String[]{"vegetarian"}, new String[]{"dairy"}),
            new Food("آيس لاتيه", 130, "كوب", new String[]{"vegetarian"}, new String[]{"dairy"}),
            new Food("كرواسون زبدة", 300, "قطعة", new String[]{"vegetarian"}, new String[]{"gluten", "dairy", "egg"}));

    private final JdbcTemplate db;

    DevNutritionSeeder(JdbcTemplate db) { this.db = db; }

    @EventListener
    @org.springframework.core.annotation.Order(20)
    void on(DemoTenantSeeded event) {
        UUID tenant = event.tenantId();
        for (Food food : FOODS) {
            Integer kcal = food.kcal();
            int protein = Math.max(1, kcal / 40);
            int carbs = Math.max(1, kcal / 12);
            int fat = Math.max(1, kcal / 60);
            db.update("""
                insert into vendor.menu_item_nutrition(tenant_id,menu_item_id,calories_kcal,protein_g,carbohydrates_g,fat_g,
                    fiber_g,serving_size,dietary_tags,allergens,verified)
                select ?,i.id,?,?,?,?,?,?,cast(? as text[]),cast(? as text[]),true
                from vendor.menu_items i
                where i.tenant_id=? and (i.name like ? or i.name_ar = ?)
                on conflict (tenant_id,menu_item_id) do nothing
                """, tenant, kcal, protein, carbs, fat, Math.max(1, kcal / 45), food.serving(),
                textArray(food.tags()), textArray(food.allergens()), tenant, "%" + food.name() + "%", food.name());
        }
    }

    private static String textArray(String[] values) {
        if (values == null || values.length == 0) return "{}";
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(values[i].replace("\"", "\\\"")).append('"');
        }
        return sb.append('}').toString();
    }
}
