package com.app.reporting;

import com.app.shared.TenantContext;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * What the company and its people owe each other over a period, and the same reports as a spreadsheet.
 *
 * <p>The dues report is the month-end settlement: one line per person, read from the ledger where every debt already
 * lives, so a shared order's allowance (money the company owes the organizer) and a meal the employee still has to pay
 * for land in the same column pair instead of in two systems.
 */
@RestController
@RequestMapping("/api/v1/reports")
class DuesReportController {

    private static final MediaType XLSX = MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final String ACCOUNTS = "hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')";

    /** The office column is what the office boy is owed, and net is the balance now: charged minus paid plus the office. */
    record DuesRow(String employee, String email, String department, BigDecimal owedByEmployee,
                   BigDecimal owedToEmployee, BigDecimal officeOwed, BigDecimal net) {
        DuesRow {
            owedByEmployee = UnifiedReportController.two(owedByEmployee); owedToEmployee = UnifiedReportController.two(owedToEmployee);
            officeOwed = UnifiedReportController.two(officeOwed); net = UnifiedReportController.two(net);
        }
    }

    record DuesReport(LocalDate from, LocalDate to, List<DuesRow> rows, BigDecimal totalOwedByEmployees,
                      BigDecimal totalOwedToEmployees, BigDecimal totalNet) {
        DuesReport {
            totalOwedByEmployees = UnifiedReportController.two(totalOwedByEmployees);
            totalOwedToEmployees = UnifiedReportController.two(totalOwedToEmployees);
            totalNet = UnifiedReportController.two(totalNet);
        }
    }

    private final JdbcTemplate db;

    DuesReportController(JdbcTemplate db) {
        this.db = db;
    }

    @GetMapping("/dues")
    @PreAuthorize(ACCOUNTS)
    DuesReport dues(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to) {
        requireOrdered(from, to);
        List<DuesRow> rows = duesRows(from, to);
        BigDecimal by = BigDecimal.ZERO, owedTo = BigDecimal.ZERO, net = BigDecimal.ZERO;
        for (DuesRow r : rows) {
            by = by.add(r.owedByEmployee());
            owedTo = owedTo.add(r.owedToEmployee());
            net = net.add(r.net());
        }
        return new DuesReport(from, to, rows, by, owedTo, net);
    }

    /** The same table as a spreadsheet, with the totals row finance signs. */
    @GetMapping("/dues.xlsx")
    @PreAuthorize(ACCOUNTS)
    ResponseEntity<byte[]> duesXlsx(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to)
            throws IOException {
        requireOrdered(from, to);
        List<DuesRow> rows = duesRows(from, to);
        String[] headers = {"employee", "email", "department", "charged_in_period", "paid_in_period", "office_owed", "net_balance"};
        List<String[]> data = new ArrayList<>();
        BigDecimal by = BigDecimal.ZERO, owedTo = BigDecimal.ZERO, office = BigDecimal.ZERO, net = BigDecimal.ZERO;
        for (DuesRow r : rows) {
            data.add(new String[]{r.employee(), r.email(), r.department(), r.owedByEmployee().toPlainString(),
                    r.owedToEmployee().toPlainString(), r.officeOwed().toPlainString(), r.net().toPlainString()});
            by = by.add(r.owedByEmployee());
            owedTo = owedTo.add(r.owedToEmployee());
            office = office.add(r.officeOwed());
            net = net.add(r.net());
        }
        return workbook("Dues", headers, data, new String[]{"total", "", "", by.toPlainString(), owedTo.toPlainString(),
                office.toPlainString(), net.toPlainString()}, "mealflow-dues.xlsx");
    }

    @GetMapping("/by-vendor.xlsx")
    @PreAuthorize(ACCOUNTS)
    ResponseEntity<byte[]> byVendorXlsx(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to)
            throws IOException {
        requireOrdered(from, to);
        List<String[]> rows = db.query("""
                select o.vendor_name, count(*)::text orders, round(coalesce(sum(o.items_total+o.delivery_fee),0),2)::text amount,
                       round(coalesce(sum(o.company_subsidy),0),2)::text subsidy, round(coalesce(sum(o.employee_pays),0),2)::text pays
                from ordering.orders o where o.tenant_id=?
                  and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?)
                  and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
                group by o.vendor_id,o.vendor_name order by sum(o.items_total+o.delivery_fee) desc
                """, (rs, n) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)},
                TenantContext.require(), from, from, to, to);
        return workbook("By vendor", new String[]{"vendor", "orders", "amount", "company_subsidy", "employee_pays"}, rows, null,
                "mealflow-by-vendor.xlsx");
    }

    @GetMapping("/by-department.xlsx")
    @PreAuthorize(ACCOUNTS)
    ResponseEntity<byte[]> byDepartmentXlsx(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to)
            throws IOException {
        requireOrdered(from, to);
        List<String[]> rows = db.query("""
                select coalesce(d.name,'Unassigned'), count(*)::text orders, round(coalesce(sum(o.items_total+o.delivery_fee),0),2)::text amount,
                       round(coalesce(sum(o.company_subsidy),0),2)::text subsidy, round(coalesce(sum(o.employee_pays),0),2)::text pays
                from ordering.orders o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
                left join company.departments d on d.id=e.department_id and d.tenant_id=e.tenant_id
                where o.tenant_id=?
                  and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?)
                  and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
                group by d.name order by sum(o.items_total+o.delivery_fee) desc
                """, (rs, n) -> new String[]{rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)},
                TenantContext.require(), from, from, to, to);
        return workbook("By department", new String[]{"department", "orders", "amount", "company_subsidy", "employee_pays"}, rows, null,
                "mealflow-by-department.xlsx");
    }

    /**
     * One line per person whose receivable is not zero in the period: charged is what they owe the company, credit is
     * what the company owes them (the allowance behind a shared order the organizer paid for), net is the difference.
     */
    /**
     * Who owes what. [charged] and [paid] are what moved in the chosen period; [office] is what is owed to the office boy
     * and [net] is the balance now - the same number the wallet prints, from the same ledgers, so finance and the person
     * are never looking at two different answers.
     */
    private List<DuesRow> duesRows(LocalDate from, LocalDate to) {
        return db.query("""
                select e.full_name, e.email, coalesce(d.name,'-') department,
                       coalesce((select sum(l.amount) from ledger.ledger_entries l
                                  where l.tenant_id=e.tenant_id and l.employee_id=e.id and l.account::text='EMPLOYEE_RECEIVABLE'
                                    and l.amount > 0
                                    and (?::date is null or (l.created_at at time zone 'Africa/Cairo')::date >= ?)
                                    and (?::date is null or (l.created_at at time zone 'Africa/Cairo')::date <= ?)),0) charged,
                       coalesce((select -sum(l.amount) from ledger.ledger_entries l
                                  where l.tenant_id=e.tenant_id and l.employee_id=e.id and l.account::text='EMPLOYEE_RECEIVABLE'
                                    and l.amount < 0
                                    and (?::date is null or (l.created_at at time zone 'Africa/Cairo')::date >= ?)
                                    and (?::date is null or (l.created_at at time zone 'Africa/Cairo')::date <= ?)),0) paid,
                       coalesce((select sum(l.amount) from ledger.ledger_entries l
                                  where l.tenant_id=e.tenant_id and l.employee_id=e.id and l.account::text='EMPLOYEE_RECEIVABLE'),0) ledger_balance,
                       coalesce((select sum(l.amount) from office.ledger_entries l where l.tenant_id=e.tenant_id and l.employee_id=e.id),0)
                     + coalesce((select sum(c.amount) from office.provider_credit c where c.tenant_id=e.tenant_id and c.employee_id=e.id and c.status='DUE'),0) office,
                       coalesce((select sum(l.amount) from office.ledger_entries l where l.tenant_id=e.tenant_id and l.employee_id=e.id),0) office_tab
                from company.employees e
                left join company.departments d on d.id = e.department_id and d.tenant_id = e.tenant_id
                where e.tenant_id = ?
                order by e.full_name
                """, (rs, n) -> new DuesRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBigDecimal(4),
                rs.getBigDecimal(5), rs.getBigDecimal(7), rs.getBigDecimal(6).add(rs.getBigDecimal(8))),
                from, from, to, to, from, from, to, to, TenantContext.require())
                .stream().filter(r -> r.owedByEmployee().signum() != 0 || r.owedToEmployee().signum() != 0
                        || r.net().signum() != 0 || r.officeOwed().signum() != 0).toList();
    }

    private static void requireOrdered(LocalDate from, LocalDate to) {
        if (from != null && to != null && to.isBefore(from)) throw new IllegalArgumentException("End date must not be before start date");
    }

    /**
     * A figure stays a figure in the sheet: a number written as text cannot be summed by whoever opens it, and
     * "1210.0000" is not how money is read. A value with a decimal point takes the money format, a whole one the count
     * format, and anything else - a name, a date - is left as the words it is.
     */
    private static void number(Row row, int column, String raw, CellStyle money, CellStyle count) {
        if (raw == null || raw.isBlank()) {
            row.createCell(column).setCellValue("");
            return;
        }
        try {
            BigDecimal value = new BigDecimal(raw.trim());
            var cell = row.createCell(column);
            cell.setCellValue(value.doubleValue());
            cell.setCellStyle(raw.indexOf('.') >= 0 ? money : count);
        } catch (NumberFormatException notANumber) {
            row.createCell(column).setCellValue(raw);
        }
    }

    static ResponseEntity<byte[]> workbook(String sheetName, String[] headers, List<String[]> rows, String[] totals, String filename)
            throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet(sheetName);
            Font bold = workbook.createFont();
            bold.setBold(true);
            CellStyle headerStyle = workbook.createCellStyle();
            headerStyle.setFont(bold);
            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                var cell = header.createCell(i);
                cell.setCellValue(headers[i]);
                cell.setCellStyle(headerStyle);
            }
            CellStyle money = workbook.createCellStyle();
            money.setDataFormat(workbook.createDataFormat().getFormat("#,##0.00"));
            CellStyle count = workbook.createCellStyle();
            count.setDataFormat(workbook.createDataFormat().getFormat("#,##0"));
            // The totals row is bold and still money: a bold cell with no format shows 1210, not 1,210.00.
            CellStyle moneyBold = workbook.createCellStyle();
            moneyBold.setFont(bold);
            moneyBold.setDataFormat(workbook.createDataFormat().getFormat("#,##0.00"));
            CellStyle countBold = workbook.createCellStyle();
            countBold.setFont(bold);
            countBold.setDataFormat(workbook.createDataFormat().getFormat("#,##0"));
            int rowNum = 1;
            for (String[] data : rows) {
                Row row = sheet.createRow(rowNum++);
                for (int i = 0; i < data.length; i++) number(row, i, data[i], money, count);
            }
            if (totals != null) {
                Row row = sheet.createRow(rowNum);
                for (int i = 0; i < totals.length; i++) {
                    number(row, i, totals[i], moneyBold, countBold);
                    var cell = row.getCell(i);
                    if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING) cell.setCellStyle(headerStyle);
                }
            }
            sheet.createFreezePane(0, 1);
            if (rowNum > 0) sheet.setAutoFilter(new CellRangeAddress(0, rowNum - 1, 0, headers.length - 1));
            for (int i = 0; i < headers.length; i++) sheet.autoSizeColumn(i);
            workbook.write(out);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + filename)
                    .contentType(XLSX).body(out.toByteArray());
        }
    }
}
