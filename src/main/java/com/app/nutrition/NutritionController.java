package com.app.nutrition;

import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

@RestController
@org.springframework.validation.annotation.Validated
@RequestMapping("/api/v1")
class NutritionController {
    private final JdbcTemplate db;
    private final com.app.audit.AuditService audit;
    NutritionController(JdbcTemplate db,com.app.audit.AuditService audit){this.db=db;this.audit=audit;}

    record NutritionRequest(@NotNull @Min(0) Integer caloriesKcal,@NotNull @DecimalMin("0") BigDecimal proteinG,
        @NotNull @DecimalMin("0") BigDecimal carbohydratesG,@NotNull @DecimalMin("0") BigDecimal fatG,
        @NotNull @DecimalMin("0") BigDecimal fiberG,String servingSize,List<String> dietaryTags,List<String> allergens,boolean verified){}
    record NutritionView(UUID menuItemId,int caloriesKcal,BigDecimal proteinG,BigDecimal carbohydratesG,
        BigDecimal fatG,BigDecimal fiberG,String servingSize,List<String> dietaryTags,List<String> allergens,boolean verified){}
    record FoodPreferencesRequest(List<String> dietaryTags,List<String> excludedAllergens,Integer dailyCalorieTarget){}
    record FoodPreferencesView(List<String> dietaryTags,List<String> excludedAllergens,Integer dailyCalorieTarget){}
    record RecommendationView(UUID menuItemId,UUID vendorId,String vendorName,String itemName,String description,
        BigDecimal price,Integer caloriesKcal,BigDecimal proteinG,List<String> dietaryTags,List<String> allergens,String reason){}
    record DailyNutritionView(java.time.LocalDate date,int caloriesKcal,BigDecimal proteinG,BigDecimal carbohydratesG,
        BigDecimal fatG,BigDecimal fiberG,Integer calorieTarget){}

    record MenuItemDietView(UUID menuItemId, List<String> dietaryTags, List<String> allergens, Integer caloriesKcal, boolean verified) {}

    /**
     * Nutrition for a whole vendor menu in one call. The menu screen needs it to flag an item that carries an allergen the
     * person excluded, and calling the single-item endpoint once per row would mean a dozen round trips per screen.
     */
    @GetMapping("/vendors/{id}/menu/nutrition")
    List<MenuItemDietView> menuNutrition(@PathVariable UUID id) {
        UUID tenant = TenantContext.require();
        return db.query("""
            select i.id, coalesce(n.dietary_tags,'{}'), coalesce(n.allergens,'{}'), n.calories_kcal, coalesce(n.verified,false)
            from vendor.menu_items i
            left join vendor.menu_item_nutrition n on n.tenant_id=i.tenant_id and n.menu_item_id=i.id
            where i.tenant_id=? and i.vendor_id=?
            order by i.sort_order, i.name
            """, (rs,n) -> new MenuItemDietView(rs.getObject(1,UUID.class), strings(rs.getArray(2)), strings(rs.getArray(3)),
                (Integer) rs.getObject(4), rs.getBoolean(5)), tenant, id);
    }

    @GetMapping("/menu-items/{id}/nutrition")
    NutritionView nutrition(@PathVariable UUID id){
        UUID tenant=TenantContext.require();
        return db.query("select * from vendor.menu_item_nutrition where tenant_id=? and menu_item_id=?",this::map,tenant,id)
            .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @PutMapping("/menu-items/{id}/nutrition")
    @PreAuthorize("hasAnyRole('VENDOR_MANAGER','COMPANY_ADMIN','SUPER_ADMIN')")
    NutritionView upsert(@PathVariable UUID id,@Valid @RequestBody NutritionRequest r){
        UUID tenant=TenantContext.require(),actor=actor();
        Integer owned=db.queryForObject("select count(*) from vendor.menu_items where tenant_id=? and id=?",
            Integer.class,tenant,id);
        if(owned==null||owned==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Menu item not found or not managed by this account");
        db.update("""
            insert into vendor.menu_item_nutrition(tenant_id,menu_item_id,calories_kcal,protein_g,carbohydrates_g,fat_g,fiber_g,serving_size,dietary_tags,allergens,verified)
            values(?,?,?,?,?,?,?, ?,cast(? as text[]),cast(? as text[]),?)
            on conflict(tenant_id,menu_item_id) do update set calories_kcal=excluded.calories_kcal,protein_g=excluded.protein_g,
            carbohydrates_g=excluded.carbohydrates_g,fat_g=excluded.fat_g,fiber_g=excluded.fiber_g,serving_size=excluded.serving_size,
            dietary_tags=excluded.dietary_tags,allergens=excluded.allergens,verified=excluded.verified,updated_at=now()
            """,tenant,id,r.caloriesKcal(),r.proteinG(),r.carbohydratesG(),r.fatG(),r.fiberG(),r.servingSize(),
            array(r.dietaryTags()),array(r.allergens()),false);
        audit.record(actor,"NUTRITION_UPDATED","MENU_ITEM",id.toString(),"{}");
        return nutrition(id);
    }


    @PostMapping("/menu-items/{id}/nutrition/verify")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    @org.springframework.web.bind.annotation.ResponseStatus(HttpStatus.NO_CONTENT)
    void verifyNutrition(@PathVariable UUID id){
        UUID tenant=TenantContext.require();
        int changed=db.update("update vendor.menu_item_nutrition set verified=true,updated_at=now() where tenant_id=? and menu_item_id=?",tenant,id);
        if(changed==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Nutrition facts not found");
        audit.record(actor(),"NUTRITION_VERIFIED","MENU_ITEM",id.toString(),"{}");
    }

    @GetMapping("/me/food-preferences")
    FoodPreferencesView preferences(){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        return db.query("select dietary_tags,excluded_allergens,daily_calorie_target from company.employee_food_preferences where tenant_id=? and employee_id=?",
            (rs,n)->new FoodPreferencesView(strings(rs.getArray(1)),strings(rs.getArray(2)),(Integer)rs.getObject(3)),tenant,employee)
            .stream().findFirst().orElse(new FoodPreferencesView(List.of(),List.of(),null));
    }

    @PutMapping("/me/food-preferences")
    FoodPreferencesView updatePreferences(@Valid @RequestBody FoodPreferencesRequest r){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        if(r.dailyCalorieTarget()!=null&&(r.dailyCalorieTarget()<500||r.dailyCalorieTarget()>10000))
            throw new IllegalArgumentException("Daily calorie target must be between 500 and 10000 kcal");
        db.update("""
            insert into company.employee_food_preferences(tenant_id,employee_id,dietary_tags,excluded_allergens,daily_calorie_target)
            values(?,?,cast(? as text[]),cast(? as text[]),?) on conflict(tenant_id,employee_id) do update set dietary_tags=excluded.dietary_tags,
            excluded_allergens=excluded.excluded_allergens,daily_calorie_target=excluded.daily_calorie_target,updated_at=now()
            """,tenant,employee,array(r.dietaryTags()),array(r.excludedAllergens()),r.dailyCalorieTarget());
        return preferences();
    }

    @GetMapping("/me/recommendations")
    List<RecommendationView> recommendations(@RequestParam(defaultValue="10") @Min(1) @Max(30) int limit){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        FoodPreferencesView pref=preferences();
        return db.query("""
            select i.id,i.vendor_id,v.name,i.name,i.description,i.price,n.calories_kcal,n.protein_g,
                   coalesce(n.dietary_tags,'{}'),coalesce(n.allergens,'{}'),
                   case when coalesce(mine.orders,0)>0 then 'You ordered this before' when coalesce(pop.orders,0)>0 then 'Popular with your company' else 'Suggested menu item' end
            from vendor.menu_items i join vendor.vendors v on v.id=i.vendor_id and v.tenant_id=i.tenant_id
            left join vendor.menu_item_nutrition n on n.tenant_id=i.tenant_id and n.menu_item_id=i.id
            left join (select oi.item_id,count(*) orders from ordering.order_items oi join ordering.orders o on o.id=oi.order_id
                       where o.tenant_id=? and o.status not in ('CANCELLED','REJECTED') group by oi.item_id) pop on pop.item_id=i.id
            left join (select oi.item_id,count(*) orders from ordering.order_items oi join ordering.orders o on o.id=oi.order_id
                       where o.tenant_id=? and o.employee_id=? and o.status not in ('CANCELLED','REJECTED') group by oi.item_id) mine on mine.item_id=i.id
            where i.tenant_id=? and i.available=true and v.active=true
              and (cardinality(?::text[])=0 or coalesce(n.dietary_tags,'{}') @> ?::text[])
              and (cardinality(?::text[])=0 or (n.menu_item_id is not null and n.verified=true and not (n.allergens && ?::text[])))
            order by coalesce(mine.orders,0) desc,coalesce(pop.orders,0) desc,i.created_at desc limit ?
            """,(rs,n)->new RecommendationView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getBigDecimal(6),(Integer)rs.getObject(7),rs.getBigDecimal(8),strings(rs.getArray(9)),
                strings(rs.getArray(10)),rs.getString(11)),tenant,tenant,employee,tenant,array(pref.dietaryTags()),
                array(pref.dietaryTags()),array(pref.excludedAllergens()),array(pref.excludedAllergens()),limit);
    }


    @GetMapping("/me/nutrition/daily")
    DailyNutritionView dailyNutrition(@RequestParam(required=false) @org.springframework.format.annotation.DateTimeFormat(iso=org.springframework.format.annotation.DateTimeFormat.ISO.DATE) java.time.LocalDate date){
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        java.time.LocalDate day=date==null?java.time.LocalDate.now(java.time.ZoneId.of("Africa/Cairo")):date;
        var rows=db.query("""
            select coalesce(sum(n.calories_kcal*oi.quantity),0)::integer,
                   coalesce(sum(n.protein_g*oi.quantity),0),coalesce(sum(n.carbohydrates_g*oi.quantity),0),
                   coalesce(sum(n.fat_g*oi.quantity),0),coalesce(sum(n.fiber_g*oi.quantity),0)
            from ordering.orders o join ordering.order_items oi on oi.order_id=o.id
            join vendor.menu_item_nutrition n on n.tenant_id=o.tenant_id and n.menu_item_id=oi.item_id
            where o.tenant_id=? and o.employee_id=? and o.status='DELIVERED'
              and (coalesce(o.delivered_at,o.created_at) at time zone 'Africa/Cairo')::date=?
            """,(rs,n)->new Object[]{rs.getInt(1),rs.getBigDecimal(2),rs.getBigDecimal(3),rs.getBigDecimal(4),rs.getBigDecimal(5)},
            tenant,employee,java.sql.Date.valueOf(day));
        Object[] totals=rows.get(0);
        Integer target=db.query("select daily_calorie_target from company.employee_food_preferences where tenant_id=? and employee_id=?",
            (rs,n)->(Integer)rs.getObject(1),tenant,employee).stream().findFirst().orElse(null);
        return new DailyNutritionView(day,(Integer)totals[0],(BigDecimal)totals[1],(BigDecimal)totals[2],
            (BigDecimal)totals[3],(BigDecimal)totals[4],target);
    }

    private NutritionView map(java.sql.ResultSet rs,int n)throws java.sql.SQLException{
        return new NutritionView(rs.getObject("menu_item_id",UUID.class),rs.getInt("calories_kcal"),rs.getBigDecimal("protein_g"),
            rs.getBigDecimal("carbohydrates_g"),rs.getBigDecimal("fat_g"),rs.getBigDecimal("fiber_g"),rs.getString("serving_size"),
            strings(rs.getArray("dietary_tags")),strings(rs.getArray("allergens")),rs.getBoolean("verified"));
    }
    private static String array(List<String> values){
        if(values==null||values.isEmpty()) return "{}";
        List<String> normalized=values.stream().filter(Objects::nonNull).map(x->x.trim().toLowerCase(Locale.ROOT))
            .filter(x->!x.isBlank()).distinct().toList();
        if(normalized.stream().anyMatch(x->!x.matches("[a-z0-9_-]{1,40}")))
            throw new IllegalArgumentException("Dietary tags and allergens may contain only letters, numbers, hyphens and underscores");
        return "{"+String.join(",",normalized)+"}";
    }
    private static List<String> strings(java.sql.Array a)throws java.sql.SQLException{return a==null?List.of():Arrays.stream((String[])a.getArray()).toList();}
    private UUID employeeId(UUID tenant){
        UUID user=actor();
        return db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",(rs,n)->rs.getObject(1,UUID.class),tenant,user)
            .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"Employee profile required"));
    }
    private UUID actor(){return UUID.fromString(SecurityContextHolder.getContext().getAuthentication().getName());}
}
