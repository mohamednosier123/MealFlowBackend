package com.app.office;

import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.Role;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The tenant used for demonstrations, and only that: profile "demo". It is a company of its own with its own id, its own
 * people and its own pantry, so nothing here can ever touch a real company's data, and the accounts all carry the demo
 * domain in their address so nobody mistakes them for real people.
 *
 * It seeds what a ten-minute demonstration needs: a stocked pantry, a month of orders, some on the company tab, some
 * paid in cash to the office boy, and a few still owed to him.
 */
@Component
@Profile("demo")
class DemoCompanySeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoCompanySeeder.class);
    private static final String PASSWORD = "Demo-2026!";
    private static final String DOMAIN = "@demo150.mealflow.local";

    private final JdbcTemplate db;
    private final CompanyApi company;

    DemoCompanySeeder(JdbcTemplate db, CompanyApi company) {
        this.db = db;
        this.company = company;
    }

    @Override
    public void run(ApplicationArguments args) {
        Integer exists = db.queryForObject("select count(*) from company.companies where name=?", Integer.class, "شركة الديمو");
        if (exists != null && exists > 0) {
            log.info("Demo company already seeded; nothing to do");
            return;
        }
        UUID tenant = company.registerCompany(new RegisterCompanyCommand("شركة الديمو", "مدير الديمو", "admin" + DOMAIN, PASSWORD)).id();
        log.info("Demo company seeded with tenant {}", tenant);

        List<UUID> departments = departments(tenant);
        List<UUID> people = employees(tenant, departments);
        List<UUID> locations = locations(tenant);
        List<Product> products = products(tenant);
        UUID officeBoy = people.get(people.size() - 1);
        provider(tenant, officeBoy);
        orders(tenant, people, locations, products, officeBoy);
        log.info("Demo company ready: admin{}, 150 employees, {} products", DOMAIN, products.size());
    }

    private record Product(UUID id, String name, BigDecimal price, boolean free) {}

    private List<UUID> departments(UUID tenant) {
        List<UUID> ids = new ArrayList<>();
        for (String name : List.of("المالية", "التقنية", "المبيعات", "الموارد البشرية", "التشغيل")) {
            UUID id = UUID.randomUUID();
            db.update("insert into company.departments(id,tenant_id,name) values (?,?,?)", id, tenant, name);
            ids.add(id);
        }
        return ids;
    }

    /** 150 people with plausible Arabic names; the last one is the office boy. */
    private List<UUID> employees(UUID tenant, List<UUID> departments) {
        String[] first = {"أحمد", "محمود", "مصطفى", "كريم", "هشام", "عمرو", "طارق", "سامح", "منى", "سارة", "نورهان", "هبة", "دينا", "ياسمين", "رنا"};
        String[] last = {"عبد الله", "السيد", "حسن", "فؤاد", "شعبان", "رمضان", "الشريف", "النجار", "عوض", "سليم", "كمال", "فهمي"};
        List<UUID> ids = new ArrayList<>();
        for (int i = 1; i <= 150; i++) {
            String name = first[i % first.length] + " " + last[(i / 3) % last.length];
            UUID department = departments.get(i % departments.size());
            boolean officeBoy = i == 150;
            var view = company.addEmployee(tenant, new AddEmployeeCommand(
                    officeBoy ? "عم صابر (مسؤول المكتب)" : name,
                    "person" + i + DOMAIN,
                    PASSWORD,
                    department,
                    officeBoy ? java.util.Set.of(Role.OFFICE_PROVIDER) : null));
            ids.add(view.id());
        }
        return ids;
    }

    private List<UUID> locations(UUID tenant) {
        UUID building = UUID.randomUUID();
        db.update("insert into office.locations(id,tenant_id,name,kind) values (?,?,?,'BUILDING')", building, tenant, "المبنى الرئيسي");
        List<UUID> ids = new ArrayList<>();
        for (String floor : List.of("الدور الأول", "الدور الثاني", "الدور الثالث")) {
            UUID id = UUID.randomUUID();
            db.update("insert into office.locations(id,tenant_id,parent_id,name,kind) values (?,?,?,?,'FLOOR')", id, tenant, building, floor);
            ids.add(id);
        }
        return ids;
    }

    private List<Product> products(UUID tenant) {
        UUID hot = category(tenant, "مشروبات ساخنة", 1);
        UUID cold = category(tenant, "مشروبات باردة", 2);
        UUID snacks = category(tenant, "سناكس", 3);
        UUID supplies = category(tenant, "مستلزمات", 4);
        List<Product> list = new ArrayList<>();
        list.add(product(tenant, hot, "شاي", "4.00", 400, false));
        list.add(product(tenant, hot, "قهوة تركي", "6.00", 300, false));
        list.add(product(tenant, hot, "نسكافيه", "8.00", 250, false));
        list.add(product(tenant, cold, "مياه معدنية", "3.00", 600, true));      // the company covers water
        list.add(product(tenant, cold, "عصير مانجو", "12.00", 120, false));
        list.add(product(tenant, snacks, "شيبسي", "7.00", 200, false));
        list.add(product(tenant, snacks, "بسكويت", "5.00", 180, false));
        list.add(product(tenant, snacks, "شوكولاتة", "15.00", 90, false));
        list.add(product(tenant, supplies, "مناديل", "10.00", 150, true));      // the company covers tissues
        list.add(product(tenant, supplies, "أكواب ورقية", "25.00", 60, true));
        return list;
    }

    private UUID category(UUID tenant, String name, int order) {
        UUID id = UUID.randomUUID();
        db.update("insert into office.categories(id,tenant_id,name,sort_order) values (?,?,?,?)", id, tenant, name, order);
        return id;
    }

    private Product product(UUID tenant, UUID category, String name, String price, int stock, boolean free) {
        UUID id = UUID.randomUUID();
        db.update("insert into office.products(id,tenant_id,category_id,name,price,stock_qty,free,available,track_stock,min_stock) values (?,?,?,?,?,?,?,true,true,20)",
                id, tenant, category, name, new BigDecimal(price), stock, free);
        return new Product(id, name, new BigDecimal(price), free);
    }

    private void provider(UUID tenant, UUID employeeId) {
        db.update("insert into office.providers(tenant_id,employee_id,active) values (?,?,true) on conflict do nothing", tenant, employeeId);
    }

    /** A month of pantry orders: two thirds on the tab, some cash, a few on credit, spread over the last thirty days. */
    private void orders(UUID tenant, List<UUID> people, List<UUID> locations, List<Product> products, UUID officeBoy) {
        Random random = new Random(20261229);
        OffsetDateTime now = OffsetDateTime.now();
        for (int i = 0; i < 140; i++) {
            UUID employee = people.get(random.nextInt(people.size() - 1));
            UUID location = locations.get(random.nextInt(locations.size()));
            int dayOffset = random.nextInt(30);
            OffsetDateTime created = now.minusDays(dayOffset).withHour(9 + random.nextInt(8)).withMinute(random.nextInt(60));
            Product product = products.get(random.nextInt(products.size()));
            String method = product.free() ? "IMMEDIATE"
                    : dayOffset < 7 && random.nextInt(4) == 0 ? "CREDIT_WEEK" : (random.nextInt(5) == 0 ? "CASH" : "TAB");
            int quantity = 1 + random.nextInt(3);
            BigDecimal total = product.free() ? BigDecimal.ZERO : product.price().multiply(BigDecimal.valueOf(quantity));
            UUID orderId = UUID.randomUUID();
            boolean delivered = dayOffset > 0;
            db.update("insert into office.orders(id,tenant_id,employee_id,location_id,status,payment_method,subtotal,total,provider_employee_id,created_at,accepted_at,delivered_at,due_date) "
                            + "values (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    orderId, tenant, employee, location, delivered ? "DELIVERED" : "PENDING", method, total, total, delivered ? officeBoy : null,
                    created, delivered ? created.plusMinutes(5) : null, delivered ? created.plusMinutes(25) : null,
                    method.equals("CREDIT_WEEK") ? created.toLocalDate().plusDays(3) : null);
            db.update("insert into office.order_items(id,tenant_id,order_id,product_id,name,unit_price,quantity,line_total,free) values (?,?,?,?,?,?,?,?,?)",
                    UUID.randomUUID(), tenant, orderId, product.id(), product.name(), product.price(), quantity, total, product.free());
            db.update("insert into office.order_events(id,tenant_id,order_id,to_status,by_user) values (?,?,?,'PENDING',?)", UUID.randomUUID(), tenant, orderId, employee);
            if (!delivered || product.free()) continue;   // a free item is the company's, never the employee's debt
            if (method.equals("TAB")) {
                db.update("insert into office.ledger_entries(id,tenant_id,employee_id,kind,amount,ref_type,ref_id,idempotency_key,memo,created_by,created_at) "
                                + "values (?,?,?,'CHARGE',?,'ORDER',?,?,?,?,?)",
                        UUID.randomUUID(), tenant, employee, total, orderId, "demo-charge-" + orderId, "Pantry order", officeBoy, created.plusMinutes(25));
                if (random.nextBoolean()) {
                    db.update("insert into office.ledger_entries(id,tenant_id,employee_id,kind,amount,ref_type,ref_id,idempotency_key,memo,created_by,created_at) "
                                    + "values (?,?,?,'PAYMENT',?,'ORDER',?,?,?,?,?)",
                            UUID.randomUUID(), tenant, employee, total.negate(), orderId, "demo-pay-" + orderId, "Paid at the office", officeBoy, created.plusDays(1));
                }
            } else if (method.equals("CASH") || method.equals("CREDIT_WEEK")) {
                db.update("insert into office.provider_credit(id,tenant_id,employee_id,provider_employee_id,order_id,amount,due_date,status,paid_at,recorded_by) values (?,?,?,?,?,?,?,?,?,?)",
                        UUID.randomUUID(), tenant, employee, officeBoy, orderId, total,
                        created.toLocalDate().plusDays(7), method.equals("CASH") ? "PAID" : "DUE",
                        method.equals("CASH") ? created.plusMinutes(25) : null, officeBoy);
            }
        }
    }
}
