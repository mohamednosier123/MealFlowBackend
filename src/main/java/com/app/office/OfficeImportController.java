package com.app.office;

import com.app.shared.ConflictException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Onboarding by spreadsheet. The administrator uploads the file they already have, sees exactly which rows will be
 * created and which cannot be read, and only then commits. Nothing is written by the preview.
 *
 * The columns are read by position and the first row is treated as a header, so an exported sheet works unchanged.
 */
@RestController
@RequestMapping("/api/v1/office/admin/import")
class OfficeImportController {

    record FileRequest(@NotBlank String filename, @NotBlank String contentBase64) {}

    record ProductRow(int row, String name, BigDecimal price, String category, Integer stock, boolean free, String error) {}
    record ProductPreview(int total, int ready, List<ProductRow> rows) {}
    record ImportResult(int created, int updated, int skipped, List<String> errors) {}

    record EmployeeRow(int row, String fullName, String email, String department, String temporaryPassword, String error) {}
    record EmployeePreview(int total, int ready, List<EmployeeRow> rows) {}

    private final JdbcTemplate db;
    private final OfficeSupport s;
    private final com.app.company.CompanyApi company;

    /** A bigger file is not an onboarding sheet. The bytes arrive base64 in a JSON body, so the size is checked first. */
    private static final int MAX_BASE64_CHARS = 8 * 1024 * 1024;
    private static final int MAX_ROWS = 2000;
    private static final int MAX_COLUMNS = 20;

    static {
        // A small .xlsx can expand into gigabytes; refuse a file whose compression ratio is not a real spreadsheet's.
        org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(0.01);
    }

    OfficeImportController(JdbcTemplate db, OfficeSupport s, com.app.company.CompanyApi company) {
        this.db = db;
        this.s = s;
        this.company = company;
    }

    /** Products: name, price, category, stock, free (yes/no). Preview only; nothing is written. */
    @PostMapping("/products/preview")
    ProductPreview previewProducts(@Valid @RequestBody FileRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        s.admin(jwt, auth);
        return products(r, false);
    }

    @PostMapping("/products/commit")
    @Transactional
    ImportResult commitProducts(@Valid @RequestBody FileRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        ProductPreview preview = products(r, false);
        int created = 0, updated = 0, skipped = 0;
        List<String> errors = new ArrayList<>();
        for (ProductRow row : preview.rows()) {
            if (row.error() != null) { skipped++; errors.add("row " + row.row() + ": " + row.error()); continue; }
            UUID category = category(c.tenant(), row.category());
            Integer exists = db.queryForObject("select count(*) from office.products where tenant_id=? and name=?", Integer.class, c.tenant(), row.name());
            if (exists != null && exists > 0) {
                db.update("update office.products set price=?,category_id=?,free=?,updated_at=now() where tenant_id=? and name=?",
                        row.price(), category, row.free(), c.tenant(), row.name());
                updated++;
            } else {
                db.update("insert into office.products(id,tenant_id,category_id,name,price,stock_qty,free,available,track_stock) values (?,?,?,?,?,?,?,true,true)",
                        UUID.randomUUID(), c.tenant(), category, row.name(), row.price(), row.stock() == null ? 0 : row.stock(), row.free());
                created++;
            }
        }
        s.audit(c, "OFFICE_IMPORT_PRODUCTS", "OFFICE_PRODUCT", c.tenant(),
                "{\"created\":" + created + ",\"updated\":" + updated + ",\"skipped\":" + skipped + "}");
        return new ImportResult(created, updated, skipped, errors);
    }

    /** Employees: name, email, department. A missing department is created; a duplicate email is refused, not overwritten. */
    @PostMapping("/employees/preview")
    EmployeePreview previewEmployees(@Valid @RequestBody FileRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        s.admin(jwt, auth);
        return employees(r, false);
    }

    @PostMapping("/employees/commit")
    @Transactional
    ImportResult commitEmployees(@Valid @RequestBody FileRequest r, @AuthenticationPrincipal Jwt jwt, Authentication auth) {
        var c = s.admin(jwt, auth);
        EmployeePreview preview = employees(r, false);
        int created = 0, skipped = 0;
        List<String> errors = new ArrayList<>();
        for (EmployeeRow row : preview.rows()) {
            if (row.error() != null) { skipped++; errors.add("row " + row.row() + ": " + row.error()); continue; }
            UUID department = row.department().isBlank() ? null : department(c.tenant(), row.department());
            try {
                company.addEmployee(c.tenant(), new com.app.company.AddEmployeeCommand(row.fullName(), row.email(), row.temporaryPassword(), department, null));
                created++;
            } catch (RuntimeException e) {
                skipped++;
                errors.add("row " + row.row() + ": " + e.getMessage());
            }
        }
        s.audit(c, "OFFICE_IMPORT_EMPLOYEES", "EMPLOYEE", c.tenant(), "{\"created\":" + created + ",\"skipped\":" + skipped + "}");
        return new ImportResult(created, 0, skipped, errors);
    }

    private EmployeePreview employees(FileRequest file, boolean unused) {
        requireReadableSize(file);
        List<EmployeeRow> rows = new ArrayList<>();
        List<List<String>> sheet = sheet(file);
        for (int i = 0; i < sheet.size(); i++) {
            List<String> cells = sheet.get(i);
            int index = i + 1;
            if (index == 1) continue;                       // header
            String name = cell(cells, 0);
            String email = cell(cells, 1);
            String dept = cell(cells, 2);
            if (name.isBlank() && email.isBlank()) continue;
            String error = null;
            if (name.isBlank()) error = "name is missing";
            else if (email.isBlank() || !email.contains("@")) error = "email is missing or not an address";
            else {
                Integer exists = db.queryForObject("select count(*) from company.employees where tenant_id=? and lower(email)=lower(?)", Integer.class, com.app.shared.TenantContext.require(), email);
                if (exists != null && exists > 0) error = "this email already has an account";
            }
            rows.add(new EmployeeRow(index, name, email, dept, temporaryPassword(), error));
        }
        int ready = (int) rows.stream().filter(r -> r.error() == null).count();
        return new EmployeePreview(rows.size(), ready, rows);
    }

    /** A one-time password the administrator hands over; the person changes it after the first sign-in. */
    private static String temporaryPassword() {
        return "Mf-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private UUID department(UUID tenant, String name) {
        return db.query("select id from company.departments where tenant_id=? and lower(name)=lower(?)", (rs, n) -> (UUID) rs.getObject(1), tenant, name.trim())
                .stream().findFirst().orElseGet(() -> {
                    UUID id = UUID.randomUUID();
                    db.update("insert into company.departments(id,tenant_id,name) values (?,?,?)", id, tenant, name.trim());
                    return id;
                });
    }

    private ProductPreview products(FileRequest file, boolean unused) {
        requireReadableSize(file);
        List<ProductRow> rows = new ArrayList<>();
        List<List<String>> sheet = sheet(file);
        for (int i = 0; i < sheet.size(); i++) {
            List<String> cells = sheet.get(i);
            int index = i + 1;
            if (index == 1) continue;                       // header
            String name = cell(cells, 0);
            if (name.isBlank()) continue;
            String priceText = cell(cells, 1);
            String category = cell(cells, 2);
            String stockText = cell(cells, 3);
            String freeText = cell(cells, 4);
            String error = null;
            BigDecimal price = null;
            Integer stock = null;
            try {
                price = new BigDecimal(priceText.replace(",", "").trim());
                if (price.signum() < 0) error = "price cannot be negative";
            } catch (RuntimeException e) {
                error = "price is not a number";
            }
            if (!stockText.isBlank()) {
                try { stock = Integer.parseInt(stockText.trim()); } catch (RuntimeException e) { error = error == null ? "stock is not a whole number" : error; }
            }
            if (category.isBlank()) error = error == null ? "category is missing" : error;
            boolean free = freeText.trim().equalsIgnoreCase("yes") || freeText.trim().equalsIgnoreCase("true")
                    || freeText.trim().equals("1") || freeText.trim().equals("مجاني");
            rows.add(new ProductRow(index, name, price, category, stock, free, error));
        }
        int ready = (int) rows.stream().filter(r -> r.error() == null).count();
        return new ProductPreview(rows.size(), ready, rows);
    }

    private UUID category(UUID tenant, String name) {
        return db.query("select id from office.categories where tenant_id=? and lower(name)=lower(?)", (rs, n) -> (UUID) rs.getObject(1), tenant, name.trim())
                .stream().findFirst().orElseGet(() -> {
                    UUID id = UUID.randomUUID();
                    db.update("insert into office.categories(id,tenant_id,name) values (?,?,?)", id, tenant, name.trim());
                    return id;
                });
    }

    private static void requireReadableSize(FileRequest file) {
        if (file.contentBase64().length() > MAX_BASE64_CHARS) throw new ConflictException("FILE_TOO_LARGE: the spreadsheet is larger than 6 MB");
    }

    /** Reads the first sheet of an .xlsx, or the text of a .csv, as rows of cells. */
    private List<List<String>> sheet(FileRequest file) {
        try {
            byte[] bytes = Base64.getDecoder().decode(file.contentBase64());
            List<List<String>> rows = new ArrayList<>();
            if (file.filename().toLowerCase().endsWith(".csv")) {
                String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
                for (String line : text.split("\\R")) {
                    if (rows.size() >= MAX_ROWS) break;
                    List<String> cells = new ArrayList<>();
                    for (String c : line.split(",", -1)) {
                        cells.add(c.trim());
                        if (cells.size() >= MAX_COLUMNS) break;
                    }
                    rows.add(cells);
                }
                return rows;
            }
            Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes));
            Sheet sheet = workbook.getSheetAt(0);
            for (Row row : sheet) {
                if (rows.size() >= MAX_ROWS) break;
                List<String> cells = new ArrayList<>();
                int columns = Math.min(MAX_COLUMNS, Math.max(5, row.getLastCellNum()));
                for (int c = 0; c < columns; c++) cells.add(cellText(row.getCell(c)));
                rows.add(cells);
            }
            return rows;
        } catch (Exception e) {
            throw new ConflictException("FILE_UNREADABLE: " + e.getMessage());
        }
    }

    private static String cell(List<String> cells, int column) {
        return column < cells.size() ? cells.get(column) : "";
    }

    private static String cellText(Cell cell) {
        if (cell == null) return "";
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue().trim();
            case NUMERIC -> {
                double v = cell.getNumericCellValue();
                yield v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
            }
            case BOOLEAN -> cell.getBooleanCellValue() ? "yes" : "no";
            default -> "";
        };
    }
}
