package com.app.office;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Office Services reports and the office boy's own performance. Everything is read from the same tables the app works on, within the caller's scope. */
@RestController
@RequestMapping("/api/v1/office")
class OfficeReportController {

    record DayRow(LocalDate day, int orders, BigDecimal sales) {}
    record CategoryRow(String category, int quantity, BigDecimal sales) {}
    record ProductRow(String product, int quantity, BigDecimal sales) {}
    record MovementRow(String product, String reason, int delta, int balanceAfter, OffsetDateTime at) {}
    record LowStockRow(UUID productId, String product, int stockQty, int minStock) {}
    record BalanceRow(UUID employeeId, String fullName, BigDecimal balance) {}
    record CollectionRow(LocalDate day, BigDecimal collected, int payments) {}
    /**
     * What one office boy handed to employees, in the two kinds the company pays for: the things it gives away (tea,
     * sugar), and the things an employee took on the company's tab and the company will settle. His own trading and the
     * cash in his hand are his business, not the company's report.
     */
    record ProviderRow(UUID employeeId, String fullName, int completed, int cancelled, int rejected, int companyFreeItems, BigDecimal companyDeferred,
                       Double avgPrepMinutes, Double avgDeliveryMinutes) {}
    record RequestStats(int total, int delivered, int rejectedOrUnavailable, int cancelled, int open, Double fulfilmentRate) {}
    /** What the coffee and water contracts put into the pantry this period, and what they cost the company. */
    record SubscriptionLine(String product, String vendor, int contracted, int delivered, BigDecimal invoiced) {}
    record SubscriptionStats(int contracts, int due, int delivered, int open, BigDecimal invoiced, BigDecimal paid, BigDecimal outstanding, List<SubscriptionLine> lines) {}
    record Report(LocalDate from, LocalDate to, List<DayRow> salesByDay, List<CategoryRow> salesByCategory, List<ProductRow> topProducts, List<MovementRow> inventoryMovements,
                  List<LowStockRow> lowStock, List<BalanceRow> outstandingBalances, List<CollectionRow> collections, List<ProviderRow> providers, RequestStats requests,
                  SubscriptionStats subscriptions) {}
    /**
     * What the company pays through the office boy: the items it gives away that he handed over, and what employees took
     * on the company's tab. His own sales are not in here - a screen of company figures with a personal sales number in
     * the middle of it reads as if the company sold it - they have their own answer at /provider/my-sales.
     */
    record Performance(int completed, Double avgPrepMinutes, Double avgDeliveryMinutes, int cancelled,
                       int companyFreeItems, BigDecimal companyDeferred) {}

    /** The office boy's own money: what he sold, and what people still owe him for it. */
    record MySales(BigDecimal totalSales, BigDecimal outstandingCollections, int orders) {}

    private final OfficeSupport s;
    private final JdbcTemplate db;
    private final ZoneId zone;

    OfficeReportController(OfficeSupport s, JdbcTemplate db, @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.s = s;
        this.db = db;
        this.zone = ZoneId.of(zone);
    }

    @GetMapping("/admin/reports")
    Report report(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.caller(jwt, auth);
        if (!c.finance()) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "Administrators and finance only");
        LocalDate end = to == null ? LocalDate.now(zone) : to, start = from == null ? end.minusDays(29) : from;
        OffsetDateTime a = start.atStartOfDay(zone).toOffsetDateTime(), b = end.plusDays(1).atStartOfDay(zone).toOffsetDateTime();
        UUID t = c.tenant();

        var days = db.query("select (delivered_at at time zone ?)::date d,count(*),coalesce(sum(total),0) from office.orders where tenant_id=? and status='DELIVERED' and delivered_at>=? and delivered_at<? group by 1 order by 1",
                (rs, n) -> new DayRow(rs.getObject(1, LocalDate.class), rs.getInt(2), OfficeSupport.money(rs.getBigDecimal(3))), zone.getId(), t, a, b);
        var categories = db.query("select c.name,sum(i.quantity),coalesce(sum(i.line_total),0) from office.order_items i join office.orders o on o.id=i.order_id join office.products p on p.id=i.product_id join office.categories c on c.id=p.category_id "
                + "where o.tenant_id=? and o.status='DELIVERED' and o.delivered_at>=? and o.delivered_at<? group by c.name order by 3 desc", (rs, n) -> new CategoryRow(rs.getString(1), rs.getInt(2), OfficeSupport.money(rs.getBigDecimal(3))), t, a, b);
        var top = db.query("select i.name,sum(i.quantity),coalesce(sum(i.line_total),0) from office.order_items i join office.orders o on o.id=i.order_id where o.tenant_id=? and o.status<>'CANCELLED' and o.status<>'REJECTED' and o.created_at>=? and o.created_at<? "
                + "group by i.name order by 2 desc, 3 desc limit 10", (rs, n) -> new ProductRow(rs.getString(1), rs.getInt(2), OfficeSupport.money(rs.getBigDecimal(3))), t, a, b);
        var movements = db.query("select p.name,x.reason,x.delta,x.balance_after,x.at from office.inventory_transactions x join office.products p on p.id=x.product_id where x.tenant_id=? and x.at>=? and x.at<? order by x.at desc limit 200",
                (rs, n) -> new MovementRow(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getObject(5, OffsetDateTime.class)), t, a, b);
        var low = db.query("select id,name,stock_qty,min_stock from office.products where tenant_id=? and track_stock and not made_to_order and stock_qty <= min_stock order by stock_qty",
                (rs, n) -> new LowStockRow((UUID) rs.getObject(1), rs.getString(2), rs.getInt(3), rs.getInt(4)), t);
        var balances = db.query("select e.id,e.full_name,sum(l.amount) from office.ledger_entries l join company.employees e on e.id=l.employee_id where l.tenant_id=? group by e.id,e.full_name having sum(l.amount) > 0 order by 3 desc",
                (rs, n) -> new BalanceRow((UUID) rs.getObject(1), rs.getString(2), OfficeSupport.money(rs.getBigDecimal(3))), t);
        var collections = db.query("select (created_at at time zone ?)::date,coalesce(sum(amount),0),count(*) from office.payments where tenant_id=? and method<>'IMMEDIATE' and created_at>=? and created_at<? group by 1 order by 1",
                (rs, n) -> new CollectionRow(rs.getObject(1, LocalDate.class), OfficeSupport.money(rs.getBigDecimal(2)), rs.getInt(3)), zone.getId(), t, a, b);
        // The things the company gives away that he handed over: free catalogue items, and free requests he bought.
        java.util.Map<UUID, Integer> freeRequests = new java.util.HashMap<>();
        db.query("select r.provider_employee_id,count(*) from office.requests r where r.tenant_id=? and r.free and r.status='DELIVERED' and r.delivered_at>=? and r.delivered_at<? group by 1",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> freeRequests.put(rs.getObject(1, UUID.class), rs.getInt(2)), t, a, b);
        var providers = db.query("select p.employee_id,e.full_name,count(*) filter (where o.status='DELIVERED'),count(*) filter (where o.status='CANCELLED'),count(*) filter (where o.status='REJECTED'),"
                        + "coalesce(sum((select count(*) from office.order_items i join office.products pr on pr.id=i.product_id where i.order_id=o.id and pr.free)) filter (where o.status='DELIVERED'),0),"
                        + "coalesce(sum(o.total) filter (where o.status='DELIVERED' and o.payment_method='TAB'),0),"
                        + "avg(extract(epoch from (o.ready_at - o.accepted_at))/60) filter (where o.ready_at is not null),"
                        + "avg(extract(epoch from (o.delivered_at - o.ready_at))/60) filter (where o.delivered_at is not null and o.ready_at is not null) from office.orders o "
                        + "join office.providers p on p.employee_id=o.provider_employee_id join company.employees e on e.id=p.employee_id where o.tenant_id=? and o.created_at>=? and o.created_at<? group by p.employee_id,e.full_name order by 7 desc",
                (rs, n) -> {
                    UUID id = (UUID) rs.getObject(1);
                    int free = rs.getInt(6) + freeRequests.getOrDefault(id, 0);
                    return new ProviderRow(id, rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), free,
                            OfficeSupport.money(rs.getBigDecimal(7)), dbl(rs, 8), dbl(rs, 9));
                }, t, a, b);
        var rq = db.query("select count(*),count(*) filter (where status='DELIVERED'),count(*) filter (where status in ('REJECTED','UNAVAILABLE')),count(*) filter (where status='CANCELLED'),"
                        + "count(*) filter (where status not in ('DELIVERED','REJECTED','UNAVAILABLE','CANCELLED')) from office.requests where tenant_id=? and created_at>=? and created_at<?",
                (rs, n) -> {
                    int total = rs.getInt(1), delivered = rs.getInt(2);
                    int decided = delivered + rs.getInt(3);
                    return new RequestStats(total, delivered, rs.getInt(3), rs.getInt(4), rs.getInt(5), decided == 0 ? null : (double) delivered / decided);
                }, t, a, b).get(0);
        var subs = subscriptionStats(t, start, end);
        return new Report(start, end, days, categories, top, movements, low, balances, collections, providers, rq, subs);
    }

    /**
     * The coffee and water contracts in the same report: what they brought into the pantry, what they cost, and what the company
     * still owes. The quantities are the office boy's confirmed deliveries, so the pantry numbers are what actually arrived.
     */
    private SubscriptionStats subscriptionStats(UUID tenant, LocalDate start, LocalDate end) {
        var counts = db.query("select count(*) from office.subscriptions where tenant_id=? and status='ACTIVE'", (rs, n) -> rs.getInt(1), tenant).get(0);
        var totals = db.query("select count(*),count(*) filter (where d.status='CONFIRMED'),count(*) filter (where d.status='OPEN') "
                        + "from office.subscription_deliveries d where d.tenant_id=? and d.due_on>=? and d.due_on<=?",
                (rs, n) -> new Object[]{rs.getInt(1), rs.getInt(2), rs.getInt(3)}, tenant, start, end).get(0);
        BigDecimal invoiced = db.queryForObject("select coalesce(sum(amount),0) from office.subscription_invoices where tenant_id=? and status<>'VOID' and issued_on>=? and issued_on<=?",
                BigDecimal.class, tenant, start, end);
        BigDecimal paid = db.queryForObject("select coalesce(sum(amount),0) from office.subscription_invoices where tenant_id=? and status='PAID' and paid_at>=? and paid_at<?",
                BigDecimal.class, tenant, start.atStartOfDay(zone).toOffsetDateTime(), end.plusDays(1).atStartOfDay(zone).toOffsetDateTime());
        BigDecimal outstanding = OfficeSupport.money(db.queryForObject("select coalesce(sum(amount),0) from office.company_account_entries where tenant_id=?", BigDecimal.class, tenant));
        var lines = db.query("select p.name,s.vendor_name,coalesce(sum(d.ordered_quantity),0),coalesce(sum(d.delivered_quantity),0),coalesce(sum(i.amount),0) "
                        + "from office.subscription_deliveries d join office.subscriptions s on s.id=d.subscription_id join office.products p on p.id=s.product_id "
                        + "left join office.subscription_invoices i on i.delivery_id=d.id and i.status<>'VOID' "
                        + "where d.tenant_id=? and d.due_on>=? and d.due_on<=? group by p.name,s.vendor_name order by 5 desc",
                (rs, n) -> new SubscriptionLine(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4), OfficeSupport.money(rs.getBigDecimal(5))), tenant, start, end);
        return new SubscriptionStats(counts, (Integer) totals[0], (Integer) totals[1], (Integer) totals[2],
                OfficeSupport.money(invoiced), OfficeSupport.money(paid), outstanding, lines);
    }

    /** Averages come back from PostgreSQL as numeric; null when there is nothing to average. */
    private static Double dbl(java.sql.ResultSet rs, int col) throws java.sql.SQLException {
        BigDecimal v = rs.getBigDecimal(col);
        return v == null ? null : Math.round(v.doubleValue() * 10) / 10.0;
    }

    /** The signed-in office boy's own numbers. */
    /** The same numbers as a file the accountant can open: one section per table, a header line each, UTF-8 with a BOM so Excel reads Arabic. */
    @GetMapping(value = "/admin/reports.csv", produces = "text/csv")
    ResponseEntity<byte[]> reportCsv(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                                     @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        Report r = report(from, to, jwt, auth);
        StringBuilder csv = new StringBuilder();
        csv.append("section,key,label,quantity,amount\n");
        r.salesByDay().forEach(d -> csv.append("day,").append(d.day()).append(",,").append(d.orders()).append(",").append(d.sales()).append('\n'));
        r.salesByCategory().forEach(c -> csv.append("category,").append(q(c.category())).append(",,").append(c.quantity()).append(",").append(c.sales()).append('\n'));
        r.topProducts().forEach(pr -> csv.append("product,").append(q(pr.product())).append(",,").append(pr.quantity()).append(",").append(pr.sales()).append('\n'));
        r.lowStock().forEach(l -> csv.append("low_stock,").append(q(l.product())).append(",,").append(l.stockQty()).append(",").append(l.minStock()).append('\n'));
        r.outstandingBalances().forEach(b -> csv.append("owed,").append(q(b.fullName())).append(",,").append(0).append(",").append(b.balance()).append('\n'));
        r.collections().forEach(col -> csv.append("collected,").append(col.day()).append(",,").append(col.payments()).append(",").append(col.collected()).append('\n'));
        r.providers().forEach(pv -> csv.append("provider,").append(q(pv.fullName())).append(",company_items,").append(pv.companyFreeItems()).append(",").append(pv.companyDeferred()).append('\n'));
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] body = csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] out = new byte[bom.length + body.length];
        System.arraycopy(bom, 0, out, 0, bom.length);
        System.arraycopy(body, 0, out, bom.length, body.length);
        return ResponseEntity.ok().header("Content-Disposition", "attachment; filename=\"office-report-" + r.from() + "-" + r.to() + ".csv\"").body(out);
    }

    private static String q(String value) {
        if (value == null) return "";
        String v = value.replace("\"", "\"\"");
        return v.contains(",") || v.contains("\"") ? "\"" + v + "\"" : v;
    }

    @GetMapping("/provider/performance")
    Performance performance(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        LocalDate end = to == null ? LocalDate.now(zone) : to, start = from == null ? end.minusDays(29) : from;
        OffsetDateTime a = start.atStartOfDay(zone).toOffsetDateTime(), b = end.plusDays(1).atStartOfDay(zone).toOffsetDateTime();
        String who = c.admin() ? "true" : "o.provider_employee_id = ?";
        Object[] args = c.admin() ? new Object[]{c.tenant(), a, b} : new Object[]{c.tenant(), a, b, c.employeeId()};
        var row = db.query("select count(*) filter (where o.status='DELIVERED'),coalesce(sum(o.total) filter (where o.status='DELIVERED'),0),count(*) filter (where o.status='CANCELLED'),"
                + "avg(extract(epoch from (o.ready_at - o.accepted_at))/60) filter (where o.ready_at is not null),avg(extract(epoch from (o.delivered_at - o.ready_at))/60) filter (where o.delivered_at is not null and o.ready_at is not null) "
                + "from office.orders o where o.tenant_id=? and o.created_at>=? and o.created_at<? and " + who, (rs, n) -> new Object[]{rs.getInt(1), rs.getBigDecimal(2), rs.getInt(3), dbl(rs, 4), dbl(rs, 5)}, args).get(0);
        // The same two figures the administrator's report reads, for the person they belong to.
        String who2 = c.admin() ? "true" : "o.provider_employee_id = ?";
        Object[] args2 = c.admin() ? new Object[]{c.tenant(), a, b} : new Object[]{c.tenant(), a, b, c.employeeId()};
        var mine = db.query("select coalesce(sum((select count(*) from office.order_items i join office.products pr on pr.id=i.product_id where i.order_id=o.id and pr.free)) filter (where o.status='DELIVERED'),0),"
                        + "coalesce(sum(o.total) filter (where o.status='DELIVERED' and o.payment_method='TAB'),0) "
                        + "from office.orders o where o.tenant_id=? and o.created_at>=? and o.created_at<? and " + who2,
                (rs, n) -> new Object[]{rs.getInt(1), rs.getBigDecimal(2)}, args2).get(0);
        Integer freeRequests = db.queryForObject("select count(*) from office.requests r where r.tenant_id=? and r.free and r.status='DELIVERED'"
                        + " and r.delivered_at>=? and r.delivered_at<?" + (c.admin() ? "" : " and r.provider_employee_id=?"), Integer.class,
                c.admin() ? new Object[]{c.tenant(), a, b} : new Object[]{c.tenant(), a, b, c.employeeId()});
        return new Performance((Integer) row[0], (Double) row[3], (Double) row[4], (Integer) row[2],
                (Integer) mine[0] + (freeRequests == null ? 0 : freeRequests), OfficeSupport.money((BigDecimal) mine[1]));
    }

    /**
     * The office boy's own books, kept apart from the company's: what he sold through the office in the period, and what
     * people still owe him for it. Always his own numbers, never the company's, whoever asks.
     */
    @GetMapping("/provider/my-sales")
    MySales mySales(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.staff(jwt, auth);
        LocalDate end = to == null ? LocalDate.now(zone) : to, start = from == null ? end.minusDays(29) : from;
        OffsetDateTime a = start.atStartOfDay(zone).toOffsetDateTime(), b = end.plusDays(1).atStartOfDay(zone).toOffsetDateTime();
        UUID me = c.employeeId();
        Integer orders = db.queryForObject("select count(*) from office.orders o where o.tenant_id=? and o.provider_employee_id=? and o.status='DELIVERED' and o.created_at>=? and o.created_at<?",
                Integer.class, c.tenant(), me, a, b);
        BigDecimal soldOrders = db.queryForObject("select coalesce(sum(o.total),0) from office.orders o where o.tenant_id=? and o.provider_employee_id=? and o.status='DELIVERED' and o.created_at>=? and o.created_at<?",
                BigDecimal.class, c.tenant(), me, a, b);
        BigDecimal soldRequests = db.queryForObject("select coalesce(sum(q.total),0) from office.requests r join office.quotations q on q.request_id=r.id and q.status='APPROVED' "
                + "where r.tenant_id=? and r.provider_employee_id=? and r.status='DELIVERED' and not r.free and r.delivered_at>=? and r.delivered_at<?",
                BigDecimal.class, c.tenant(), me, a, b);
        // What is still in people's pockets: his own credit, all of it, because a debt does not expire with a period.
        BigDecimal owed = db.queryForObject("select coalesce(sum(pc.amount),0) from office.provider_credit pc where pc.tenant_id=? and pc.provider_employee_id=? and pc.status='DUE'",
                BigDecimal.class, c.tenant(), me);
        BigDecimal total = (soldOrders == null ? BigDecimal.ZERO : soldOrders).add(soldRequests == null ? BigDecimal.ZERO : soldRequests);
        return new MySales(OfficeSupport.money(total), OfficeSupport.money(owed == null ? BigDecimal.ZERO : owed), orders == null ? 0 : orders);
    }
}
