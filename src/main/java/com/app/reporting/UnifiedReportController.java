package com.app.reporting;

import com.app.shared.TenantContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * One report across the three places a person can spend the company's money: the restaurant orders, the buffet and the
 * office boy. Their ledgers stay separate - the office boy's money is not the restaurant's - but the person reading the
 * report sees one line per person, and the owner sees one total, because "how much did we spend" cannot be answered
 * from three screens.
 */
@RestController
@RequestMapping("/api/v1/reports")
class UnifiedReportController {

    private static final String ACCOUNTS = "hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')";

    /** One person's month in one line: what each place cost, what is still on them, and what the company carried. */
    record EmployeeRow(UUID employeeId, String employee, String email,
                       BigDecimal restaurantsSpent, BigDecimal restaurantsOwed,
                       BigDecimal buffetSpent, BigDecimal buffetOwed,
                       BigDecimal officeSpent, BigDecimal officeOwed,
                       BigDecimal groupOwed, BigDecimal otherOwed,
                       BigDecimal allowanceUsed, BigDecimal totalSpent, BigDecimal totalOwed) {
        /** Every figure on this row is money, and money is written with two decimals or not at all. */
        EmployeeRow {
            restaurantsSpent = two(restaurantsSpent); restaurantsOwed = two(restaurantsOwed);
            buffetSpent = two(buffetSpent); buffetOwed = two(buffetOwed);
            officeSpent = two(officeSpent); officeOwed = two(officeOwed);
            groupOwed = two(groupOwed); otherOwed = two(otherOwed);
            allowanceUsed = two(allowanceUsed); totalSpent = two(totalSpent); totalOwed = two(totalOwed);
        }
    }

    /**
     * What the owner is looking at. consumption is what was eaten and used, gross - the company's share included - so
     * it is not the same number as the employee's wallet, which counts only their own part; owedByEmployees is the same
     * money the wallet calls outstanding, so the two can be read side by side.
     */
    record Totals(BigDecimal consumption, BigDecimal allowances, BigDecimal restaurantsSpent, BigDecimal buffetSpent,
                  BigDecimal officeSpent, BigDecimal cateringSpent, BigDecimal cateringOwed, BigDecimal owedByEmployees) {
        Totals {
            consumption = two(consumption); allowances = two(allowances); restaurantsSpent = two(restaurantsSpent);
            buffetSpent = two(buffetSpent); officeSpent = two(officeSpent); cateringSpent = two(cateringSpent);
            cateringOwed = two(cateringOwed); owedByEmployees = two(owedByEmployees);
        }
    }

    /** Money as every screen and every export prints it: two decimals, half up. */
    static BigDecimal two(BigDecimal value) {
        return value == null ? BigDecimal.ZERO.setScale(2) : value.setScale(2, java.math.RoundingMode.HALF_UP);
    }

    record UnifiedReport(LocalDate from, LocalDate to, Totals totals, List<EmployeeRow> rows) {}

    private final JdbcTemplate db;
    private final com.app.ledger.LedgerApi ledger;
    private final ZoneId zone;

    UnifiedReportController(JdbcTemplate db, com.app.ledger.LedgerApi ledger, @Value("${app.business-zone:Africa/Cairo}") String zone) {
        this.db = db;
        this.ledger = ledger;
        this.zone = ZoneId.of(zone);
    }

    @GetMapping("/unified")
    @PreAuthorize(ACCOUNTS)
    UnifiedReport unified(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        UUID tenant = TenantContext.require();
        OffsetDateTime start = (from == null ? LocalDate.now(zone).withDayOfMonth(1) : from).atStartOfDay(zone).toOffsetDateTime();
        OffsetDateTime end = (to == null ? LocalDate.now(zone) : to).plusDays(1).atStartOfDay(zone).toOffsetDateTime();
        Map<UUID, Row> rows = new LinkedHashMap<>();

        db.query("""
                select o.employee_id, coalesce(e.full_name,'-'), coalesce(u.email,''),
                       coalesce(sum(o.items_total + o.delivery_fee),0),
                       coalesce(sum(case when o.payment_mode <> 'CASH' then o.employee_pays else 0 end),0),
                       coalesce(sum(o.company_subsidy),0)
                  from ordering.orders o
                  left join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
                  left join identity.users u on u.id=e.user_id
                 where o.tenant_id=? and o.status not in ('CANCELLED','REJECTED','SHARED') and o.created_at>=? and o.created_at<?
                 group by 1,2,3
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    UUID id = rs.getObject(1, UUID.class);
                    String name = rs.getString(2), email = rs.getString(3);
                    Row row = rows.computeIfAbsent(id, k -> new Row(name, email));
                    row.restaurants(rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6));
                }, tenant, start, end);

        db.query("""
                select r.employee_id, coalesce(e.full_name,'-'), coalesce(u.email,''),
                       coalesce(sum(r.charge_amount),0),
                       coalesce(sum(case when r.cash_collected_at is null and r.payment_mode <> 'CASH' then r.employee_pays else 0 end),0),
                       coalesce(sum(r.company_subsidy),0)
                  from buffet_reservations r
                  left join company.employees e on e.id=r.employee_id and e.tenant_id=r.tenant_id
                  left join identity.users u on u.id=e.user_id
                 where r.tenant_id=? and r.status in ('CONFIRMED','DELIVERED','COMPLETED') and r.created_at>=? and r.created_at<?
                 group by 1,2,3
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    UUID id = rs.getObject(1, UUID.class);
                    String name = rs.getString(2), email = rs.getString(3);
                    Row row = rows.computeIfAbsent(id, k -> new Row(name, email));
                    row.buffet(rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getBigDecimal(6));
                }, tenant, start, end);

        // One source for the office column: the ledger. A shop order and a request the office boy bought both post a
        // charge there, so reading the two tables beside it counted the same purchase twice - the account said 40 and
        // the report said 180 for a person who spent 180, of which 140 was on the office boy's own money.
        db.query("""
                select l.employee_id, coalesce(e.full_name,'-'), coalesce(u.email,''), coalesce(sum(l.amount),0)
                  from office.ledger_entries l
                  left join company.employees e on e.id=l.employee_id and e.tenant_id=l.tenant_id
                  left join identity.users u on u.id=e.user_id
                 where l.tenant_id=? and l.kind in ('CHARGE','REFUND') and l.created_at>=? and l.created_at<?
                 group by 1,2,3
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    UUID id = rs.getObject(1, UUID.class);
                    String name = rs.getString(2), email = rs.getString(3);
                    rows.computeIfAbsent(id, k -> new Row(name, email)).officeSpent(rs.getBigDecimal(4));
                }, tenant, start, end);

        // What the person owes the office: the company tab plus the office boy's own credit, all of it, because a debt is
        // a balance and not a figure for a period. It is the same query the wallet runs, so the two screens cannot differ.
        db.query("""
                select e.id,
                       coalesce((select sum(l.amount) from office.ledger_entries l where l.tenant_id=e.tenant_id and l.employee_id=e.id),0)
                     + coalesce((select sum(c.amount) from office.provider_credit c where c.tenant_id=e.tenant_id and c.employee_id=e.id and c.status='DUE'),0)
                  from company.employees e
                 where e.tenant_id=?
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs -> {
                    BigDecimal owedOffice = rs.getBigDecimal(2);
                    if (owedOffice == null || owedOffice.signum() == 0) return;
                    rows.computeIfAbsent(rs.getObject(1, UUID.class), k -> new Row("-", "")).officeOwed = owedOffice;
                }, tenant);

        // What is still owed comes from the ledger, the same answer the wallet gives: the reservations table says what was
        // booked, the ledger says what is still on the person, and only one of them can be the number on a screen.
        // It is a balance, not a figure for a period, so the chosen dates do not narrow it: they narrow what was spent.
        Map<UUID, com.app.ledger.OwedBreakdown> owedByPerson = ledger.owedByEmployee(tenant, null, null);
        for (Map.Entry<UUID, com.app.ledger.OwedBreakdown> e : owedByPerson.entrySet()) {
            Row row = rows.computeIfAbsent(e.getKey(), k -> new Row("-", ""));
            row.owed(e.getValue().orders(), e.getValue().buffet(), e.getValue().group(), e.getValue().other());
        }

        List<EmployeeRow> out = new ArrayList<>();
        for (Map.Entry<UUID, Row> e : rows.entrySet()) {
            Row r = e.getValue();
            out.add(new EmployeeRow(e.getKey(), r.name, r.email, r.restaurantsSpent, r.restaurantsOwed, r.buffetSpent,
                    r.buffetOwed, r.officeSpent, r.officeOwed, r.groupOwed, r.otherOwed, r.allowanceUsed,
                    r.restaurantsSpent.add(r.buffetSpent).add(r.officeSpent),
                    r.restaurantsOwed.add(r.buffetOwed).add(r.groupOwed).add(r.otherOwed).add(r.officeOwed)));
        }
        out.sort((a, b) -> b.totalSpent().compareTo(a.totalSpent()));
        BigDecimal consumption = BigDecimal.ZERO, allowances = BigDecimal.ZERO, rest = BigDecimal.ZERO, buf = BigDecimal.ZERO,
                office = BigDecimal.ZERO, owed = BigDecimal.ZERO;
        for (EmployeeRow r : out) {
            consumption = consumption.add(r.totalSpent());
            allowances = allowances.add(r.allowanceUsed());
            rest = rest.add(r.restaurantsSpent());
            buf = buf.add(r.buffetSpent());
            office = office.add(r.officeSpent());
            owed = owed.add(r.totalOwed());
        }
        // Catering is the company's own spend, never an employee's: it is a total, not a column on somebody's line.
        BigDecimal cateringSpent = db.queryForObject("select coalesce(sum(o.total),0) from catering.events e join catering.offers o on o.event_id=e.id and o.selected "
                + "where e.tenant_id=? and e.status='RECEIVED' and e.received_at>=? and e.received_at<?", BigDecimal.class, tenant, start, end);
        BigDecimal cateringOwed = db.queryForObject("select coalesce(sum(o.amount),0) from vendor_settlement_orders o join vendor_settlements s on s.id=o.settlement_id "
                + "where s.tenant_id=? and o.source_type='CATERING' and s.status in ('DRAFT','APPROVED')", BigDecimal.class, tenant);
        return new UnifiedReport(start.toLocalDate(), end.minusDays(1).toLocalDate(),
                new Totals(consumption, allowances, rest, buf, office, cateringSpent == null ? BigDecimal.ZERO : cateringSpent,
                        cateringOwed == null ? BigDecimal.ZERO : cateringOwed, owed), out);
    }

    /** The same table as a spreadsheet, with the row the owner signs. */
    @GetMapping("/unified.xlsx")
    @PreAuthorize(ACCOUNTS)
    org.springframework.http.ResponseEntity<byte[]> unifiedXlsx(@RequestParam(required = false) LocalDate from,
                                                                @RequestParam(required = false) LocalDate to) throws java.io.IOException {
        UnifiedReport r = unified(from, to);
        String[] headers = {"employee", "email", "restaurants_spent", "restaurants_owed", "buffet_spent", "buffet_owed",
                "office_spent", "office_owed", "group_owed", "other_owed", "allowance_used", "total_spent", "total_owed"};
        List<String[]> data = new ArrayList<>();
        for (EmployeeRow e : r.rows()) {
            data.add(new String[]{e.employee(), e.email(), e.restaurantsSpent().toPlainString(), e.restaurantsOwed().toPlainString(),
                    e.buffetSpent().toPlainString(), e.buffetOwed().toPlainString(), e.officeSpent().toPlainString(),
                    e.officeOwed().toPlainString(), e.groupOwed().toPlainString(), e.otherOwed().toPlainString(),
                    e.allowanceUsed().toPlainString(), e.totalSpent().toPlainString(), e.totalOwed().toPlainString()});
        }
        Totals t = r.totals();
        String[] totals = {"total", "", t.restaurantsSpent().toPlainString(), "", t.buffetSpent().toPlainString(), "",
                t.officeSpent().toPlainString(), "", "", "", t.allowances().toPlainString(), t.consumption().toPlainString(),
                t.owedByEmployees().toPlainString()};
        return DuesReportController.workbook("Unified", headers, data, totals, "mealflow-unified.xlsx");
    }

    private static final class Row {
        final String name;
        final String email;
        BigDecimal restaurantsSpent = BigDecimal.ZERO, restaurantsOwed = BigDecimal.ZERO, allowanceUsed = BigDecimal.ZERO;
        BigDecimal buffetSpent = BigDecimal.ZERO, buffetOwed = BigDecimal.ZERO;
        BigDecimal officeSpent = BigDecimal.ZERO, officeOwed = BigDecimal.ZERO;
        BigDecimal groupOwed = BigDecimal.ZERO, otherOwed = BigDecimal.ZERO;

        Row(String name, String email) {
            this.name = name == null || name.isBlank() ? "-" : name;
            this.email = email == null ? "" : email;
        }

        Row restaurants(BigDecimal spent, BigDecimal owed, BigDecimal allowance) {
            restaurantsSpent = spent;
            restaurantsOwed = owed;
            allowanceUsed = allowanceUsed.add(allowance);
            return this;
        }

        Row buffet(BigDecimal spent, BigDecimal owed, BigDecimal allowance) {
            buffetSpent = spent;
            buffetOwed = owed;
            allowanceUsed = allowanceUsed.add(allowance);
            return this;
        }

        Row officeSpent(BigDecimal spent) {
            officeSpent = officeSpent.add(spent == null ? BigDecimal.ZERO : spent);
            return this;
        }

        /**
         * The owed numbers, from the ledger, each under its own name: food orders, the buffet, shared orders, and what is
         * on the account for no order at all. The office boy's money is a different ledger and comes from its own query,
         * so a column never carries somebody else's number.
         */
        Row owed(BigDecimal orders, BigDecimal buffet, BigDecimal group, BigDecimal other) {
            restaurantsOwed = orders;
            buffetOwed = buffet;
            groupOwed = group;
            otherOwed = other;
            return this;
        }
    }
}
