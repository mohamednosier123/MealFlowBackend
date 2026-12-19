create table vendor.menu_item_nutrition (
 tenant_id uuid not null, menu_item_id uuid not null references vendor.menu_items(id) on delete cascade,
 calories_kcal integer not null check(calories_kcal>=0),
 protein_g numeric(8,2) not null default 0 check(protein_g>=0),
 carbohydrates_g numeric(8,2) not null default 0 check(carbohydrates_g>=0),
 fat_g numeric(8,2) not null default 0 check(fat_g>=0),
 fiber_g numeric(8,2) not null default 0 check(fiber_g>=0),
 serving_size varchar(80), dietary_tags text[] not null default '{}',
 allergens text[] not null default '{}', verified boolean not null default false,
 updated_at timestamptz not null default now(),
 primary key(tenant_id,menu_item_id)
);
create table company.employee_food_preferences (
 tenant_id uuid not null, employee_id uuid not null references company.employees(id) on delete cascade,
 dietary_tags text[] not null default '{}', excluded_allergens text[] not null default '{}',
 daily_calorie_target integer check(daily_calorie_target is null or daily_calorie_target between 500 and 10000),
 updated_at timestamptz not null default now(), primary key(tenant_id,employee_id)
);
create index ix_menu_nutrition_tags on vendor.menu_item_nutrition using gin(dietary_tags);
create index ix_menu_nutrition_allergens on vendor.menu_item_nutrition using gin(allergens);
