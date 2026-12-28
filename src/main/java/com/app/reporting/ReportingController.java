package com.app.reporting;

import com.app.shared.TenantContext;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/reports")
class ReportingController {
    private final JdbcTemplate db;
    ReportingController(JdbcTemplate db){this.db=db;}
    record Summary(long orders,String amount,String companySubsidy,String employeePays){}
    record DimensionSummary(String name,long orders,String amount,String companySubsidy,String employeePays){}
    @GetMapping("/orders/summary") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    Summary summary(){
        return db.queryForObject("""
            select count(*) orders,coalesce(sum(items_total+delivery_fee),0)::text amount,
            coalesce(sum(company_subsidy),0)::text subsidy,coalesce(sum(employee_pays),0)::text employee_pays
            from ordering.orders where tenant_id=?
            """,(rs,n)->new Summary(rs.getLong("orders"),rs.getString("amount"),rs.getString("subsidy"),rs.getString("employee_pays")),TenantContext.require());
    }
    @GetMapping("/orders/analytics") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    Summary analytics(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to,
                      @RequestParam(required=false) java.util.UUID departmentId,@RequestParam(required=false) java.util.UUID vendorId){
        return db.queryForObject("""
            select count(*) orders,coalesce(sum(o.items_total+o.delivery_fee),0)::text amount,
            coalesce(sum(o.company_subsidy),0)::text subsidy,coalesce(sum(o.employee_pays),0)::text employee_pays
            from ordering.orders o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
            where o.tenant_id=? and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
              and (?::uuid is null or e.department_id=?) and (?::uuid is null or o.vendor_id=?)
            """,(rs,n)->new Summary(rs.getLong("orders"),rs.getString("amount"),rs.getString("subsidy"),rs.getString("employee_pays")),
            TenantContext.require(),from,from,to,to,departmentId,departmentId,vendorId,vendorId);
    }
    @GetMapping("/orders/by-department") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    List<DimensionSummary> byDepartment(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to){
        return db.query("""
            select coalesce(d.name,'Unassigned') name,count(*) orders,coalesce(sum(o.items_total+o.delivery_fee),0)::text amount,
            coalesce(sum(o.company_subsidy),0)::text subsidy,coalesce(sum(o.employee_pays),0)::text employee_pays
            from ordering.orders o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
            left join company.departments d on d.id=e.department_id and d.tenant_id=e.tenant_id
            where o.tenant_id=? and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
            group by d.name order by sum(o.items_total+o.delivery_fee) desc
            """,(rs,n)->new DimensionSummary(rs.getString("name"),rs.getLong("orders"),rs.getString("amount"),rs.getString("subsidy"),rs.getString("employee_pays")),
            TenantContext.require(),from,from,to,to);
    }
    @GetMapping("/orders/by-vendor") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    List<DimensionSummary> byVendor(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to){
        return db.query("""
            select o.vendor_name name,count(*) orders,coalesce(sum(o.items_total+o.delivery_fee),0)::text amount,
            coalesce(sum(o.company_subsidy),0)::text subsidy,coalesce(sum(o.employee_pays),0)::text employee_pays
            from ordering.orders o where o.tenant_id=? and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
            group by o.vendor_id,o.vendor_name order by sum(o.items_total+o.delivery_fee) desc
            """,(rs,n)->new DimensionSummary(rs.getString("name"),rs.getLong("orders"),rs.getString("amount"),rs.getString("subsidy"),rs.getString("employee_pays")),
            TenantContext.require(),from,from,to,to);
    }

    private static final String[] EXPORT_HEADERS={"order_id","employee_id","vendor","status","payment_status","items_total","delivery_fee","company_subsidy","employee_pays","created_at"};
    private List<String[]> exportRows(java.time.LocalDate from,java.time.LocalDate to,java.util.UUID departmentId,java.util.UUID vendorId){
        return db.query("""
            select o.id,o.employee_id,o.vendor_name,o.status,o.payment_status,o.items_total,o.delivery_fee,o.company_subsidy,o.employee_pays,o.created_at
            from ordering.orders o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
            where o.tenant_id=? and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
              and (?::uuid is null or e.department_id=?) and (?::uuid is null or o.vendor_id=?) order by o.created_at desc limit 10000
            """,(rs,n)->new String[]{rs.getString("id"),rs.getString("employee_id"),rs.getString("vendor_name"),rs.getString("status"),
            rs.getString("payment_status"),rs.getString("items_total"),rs.getString("delivery_fee"),rs.getString("company_subsidy"),
            rs.getString("employee_pays"),rs.getString("created_at")},TenantContext.require(),from,from,to,to,departmentId,departmentId,vendorId,vendorId);
    }
    private static String safeCsv(String value){
        String v=value==null?"":value;
        if(!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0))>=0) v="'"+v;
        return "\""+v.replace("\"","\"\"")+"\"";
    }
    @GetMapping(value="/orders.xlsx",produces="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    ResponseEntity<byte[]> exportXlsx(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to,
                                      @RequestParam(required=false) java.util.UUID departmentId,@RequestParam(required=false) java.util.UUID vendorId) throws IOException {
        if(from!=null&&to!=null&&to.isBefore(from)) throw new IllegalArgumentException("End date must not be before start date");
        try(var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook();var out=new ByteArrayOutputStream()){
            var sheet=workbook.createSheet("Orders"); var header=sheet.createRow(0);
            for(int i=0;i<EXPORT_HEADERS.length;i++) header.createCell(i).setCellValue(EXPORT_HEADERS[i]);
            int rowNum=1;
            for(String[] data:exportRows(from,to,departmentId,vendorId)){
                var row=sheet.createRow(rowNum++);
                for(int i=0;i<data.length;i++) row.createCell(i).setCellValue(data[i]==null?"":data[i]);
            }
            sheet.createFreezePane(0,1); sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0,Math.max(0,rowNum-1),0,EXPORT_HEADERS.length-1));
            for(int i=0;i<EXPORT_HEADERS.length;i++) sheet.autoSizeColumn(i);
            workbook.write(out);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=mealflow-orders.xlsx")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(out.toByteArray());
        }
    }
    /** One row per active employee: what the company spent on them, what they paid themselves, and when they last ate. */
    private static final String[] CONSUMPTION_HEADERS={"employee","department","orders","total","company_subsidy","employee_pays","last_order"};
    @GetMapping(value="/consumption.xlsx",produces="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    ResponseEntity<byte[]> consumptionXlsx(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to,
                                           @RequestParam(required=false) java.util.UUID departmentId) throws IOException {
        if(from!=null&&to!=null&&to.isBefore(from)) throw new IllegalArgumentException("End date must not be before start date");
        List<String[]> rows=db.query("""
            select e.full_name,coalesce(d.name,'-') department,count(o.id)::text orders,
            coalesce(sum(o.items_total+o.delivery_fee),0)::text total,coalesce(sum(o.company_subsidy),0)::text subsidy,
            coalesce(sum(o.employee_pays),0)::text pays,coalesce(max(o.created_at)::text,'-') last_order
            from company.employees e left join company.departments d on d.id=e.department_id and d.tenant_id=e.tenant_id
            left join ordering.orders o on o.employee_id=e.id and o.tenant_id=e.tenant_id and o.status not in ('CANCELLED','REJECTED')
              and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
            where e.tenant_id=? and e.active and (?::uuid is null or e.department_id=?)
            group by e.full_name,d.name order by coalesce(sum(o.items_total+o.delivery_fee),0) desc,e.full_name
            """,(rs,n)->new String[]{rs.getString("full_name"),rs.getString("department"),rs.getString("orders"),rs.getString("total"),
            rs.getString("subsidy"),rs.getString("pays"),rs.getString("last_order")},
            from,from,to,to,TenantContext.require(),departmentId,departmentId);
        try(var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook();var out=new ByteArrayOutputStream()){
            var sheet=workbook.createSheet("Consumption");
            var header=sheet.createRow(0);
            var bold=workbook.createFont(); bold.setBold(true);
            var headerStyle=workbook.createCellStyle(); headerStyle.setFont(bold);
            for(int i=0;i<CONSUMPTION_HEADERS.length;i++){var c=header.createCell(i);c.setCellValue(CONSUMPTION_HEADERS[i]);c.setCellStyle(headerStyle);}
            int rowNum=1; double total=0,subsidy=0,pays=0;
            for(String[] data:rows){
                var row=sheet.createRow(rowNum++);
                for(int i=0;i<data.length;i++) row.createCell(i).setCellValue(data[i]==null?"":data[i]);
                try{total+=Double.parseDouble(data[3]);subsidy+=Double.parseDouble(data[4]);pays+=Double.parseDouble(data[5]);}catch(NumberFormatException ignored){}
            }
            var sumRow=sheet.createRow(rowNum);
            for(int i=0;i<CONSUMPTION_HEADERS.length;i++) sumRow.createCell(i).setCellStyle(headerStyle);
            sumRow.getCell(0).setCellValue("total");
            sumRow.createCell(3).setCellValue(Math.round(total*100)/100.0);
            sumRow.createCell(4).setCellValue(Math.round(subsidy*100)/100.0);
            sumRow.createCell(5).setCellValue(Math.round(pays*100)/100.0);
            sheet.createFreezePane(0,1);
            sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0,Math.max(0,rowNum-1),0,CONSUMPTION_HEADERS.length-1));
            for(int i=0;i<CONSUMPTION_HEADERS.length;i++) sheet.autoSizeColumn(i);
            workbook.write(out);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=mealflow-consumption.xlsx")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(out.toByteArray());
        }
    }
    @GetMapping(value="/orders.pdf",produces="application/pdf")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    ResponseEntity<byte[]> exportPdf(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to,
                                     @RequestParam(required=false) java.util.UUID departmentId,@RequestParam(required=false) java.util.UUID vendorId) throws IOException {
        if(from!=null&&to!=null&&to.isBefore(from)) throw new IllegalArgumentException("End date must not be before start date");
        List<String[]> rows=exportRows(from,to,departmentId,vendorId);
        try(var document=new org.apache.pdfbox.pdmodel.PDDocument();var out=new ByteArrayOutputStream()){
            var font=new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA);
            int pages=Math.max(1,(rows.size()+47)/48);
            for(int pageIndex=0;pageIndex<pages;pageIndex++){
                var page=new org.apache.pdfbox.pdmodel.PDPage(org.apache.pdfbox.pdmodel.common.PDRectangle.A4);
                document.addPage(page);
                try(var stream=new org.apache.pdfbox.pdmodel.PDPageContentStream(document,page)){
                    stream.beginText();stream.setFont(font,8);stream.newLineAtOffset(30,800);stream.setLeading(12);
                    stream.showText("MealFlow Orders Report | Generated: "+java.time.OffsetDateTime.now());stream.newLine();
                    stream.showText("Date range: "+(from==null?"All":from)+" to "+(to==null?"All":to));stream.newLine();stream.newLine();
                    stream.showText("ID | Vendor | Status | Total | Subsidy | Employee");stream.newLine();
                    int first=pageIndex*48,last=Math.min(rows.size(),first+48);
                    for(int i=first;i<last;i++){
                        String[] r=rows.get(i);
                        String line=(r[0].length()>8?r[0].substring(0,8):r[0])+" | "+ascii(r[2],18)+" | "+r[3]+" | "+r[5]+" | "+r[7]+" | "+r[8];
                        if(line.length()>115)line=line.substring(0,115);
                        stream.showText(line);stream.newLine();
                    }
                    if(rows.isEmpty()){stream.showText("No orders found for the selected filters.");stream.newLine();}
                    stream.endText();
                }
            }
            document.save(out);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=mealflow-orders.pdf")
                .contentType(MediaType.APPLICATION_PDF).body(out.toByteArray());
        }
    }
    private static String ascii(String value,int max){
        if(value==null)return "";
        String normalized=java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFD).replaceAll("\\p{M}","");
        String result=normalized.replaceAll("[^\\x20-\\x7E]","?");
        return result.length()>max?result.substring(0,max):result;
    }

    @GetMapping(value="/orders.csv",produces="text/csv") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    ResponseEntity<byte[]> exportOrders(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to,
                                        @RequestParam(required=false) java.util.UUID departmentId,@RequestParam(required=false) java.util.UUID vendorId){
        if(from!=null&&to!=null&&to.isBefore(from)) throw new IllegalArgumentException("End date must not be before start date");
        List<String[]> rows=exportRows(from,to,departmentId,vendorId);
        StringBuilder csv=new StringBuilder("order_id,employee_id,vendor,status,payment_status,items_total,delivery_fee,company_subsidy,employee_pays,created_at\n");
        for(String[] row:rows){for(int i=0;i<row.length;i++){if(i>0)csv.append(',');csv.append(safeCsv(row[i]));}csv.append('\n');}
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=mealflow-orders.csv")
            .contentType(new MediaType("text","csv",StandardCharsets.UTF_8)).body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }
}
