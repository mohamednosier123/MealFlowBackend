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
            select count(*) orders,round(coalesce(sum(items_total+delivery_fee),0),2)::text amount,
            round(coalesce(sum(company_subsidy),0),2)::text subsidy,round(coalesce(sum(employee_pays),0),2)::text employee_pays
            from ordering.orders where tenant_id=? and status <> 'SHARED'
            """,(rs,n)->new Summary(rs.getLong("orders"),rs.getString("amount"),rs.getString("subsidy"),rs.getString("employee_pays")),TenantContext.require());
    }
    @GetMapping("/orders/analytics") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    Summary analytics(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to,
                      @RequestParam(required=false) java.util.UUID departmentId,@RequestParam(required=false) java.util.UUID vendorId){
        return db.queryForObject("""
            select count(*) orders,round(coalesce(sum(o.items_total+o.delivery_fee),0),2)::text amount,
            round(coalesce(sum(o.company_subsidy),0),2)::text subsidy,round(coalesce(sum(o.employee_pays),0),2)::text employee_pays
            from ordering.orders o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
            where o.tenant_id=? and o.status <> 'SHARED' and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
              and (?::uuid is null or e.department_id=?) and (?::uuid is null or o.vendor_id=?)
            """,(rs,n)->new Summary(rs.getLong("orders"),rs.getString("amount"),rs.getString("subsidy"),rs.getString("employee_pays")),
            TenantContext.require(),from,from,to,to,departmentId,departmentId,vendorId,vendorId);
    }
    @GetMapping("/orders/by-department") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    List<DimensionSummary> byDepartment(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to){
        return db.query("""
            select coalesce(d.name,'Unassigned') name,count(*) orders,round(coalesce(sum(o.items_total+o.delivery_fee),0),2)::text amount,
            round(coalesce(sum(o.company_subsidy),0),2)::text subsidy,round(coalesce(sum(o.employee_pays),0),2)::text employee_pays
            from ordering.orders o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
            left join company.departments d on d.id=e.department_id and d.tenant_id=e.tenant_id
            where o.tenant_id=? and o.status <> 'SHARED' and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
            group by d.name order by sum(o.items_total+o.delivery_fee) desc
            """,(rs,n)->new DimensionSummary(rs.getString("name"),rs.getLong("orders"),rs.getString("amount"),rs.getString("subsidy"),rs.getString("employee_pays")),
            TenantContext.require(),from,from,to,to);
    }
    @GetMapping("/orders/by-vendor") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    List<DimensionSummary> byVendor(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to){
        return db.query("""
            select o.vendor_name name,count(*) orders,round(coalesce(sum(o.items_total+o.delivery_fee),0),2)::text amount,
            round(coalesce(sum(o.company_subsidy),0),2)::text subsidy,round(coalesce(sum(o.employee_pays),0),2)::text employee_pays
            from ordering.orders o where o.tenant_id=? and o.status <> 'SHARED' and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
            group by o.vendor_id,o.vendor_name order by sum(o.items_total+o.delivery_fee) desc
            """,(rs,n)->new DimensionSummary(rs.getString("name"),rs.getLong("orders"),rs.getString("amount"),rs.getString("subsidy"),rs.getString("employee_pays")),
            TenantContext.require(),from,from,to,to);
    }

    private static final String[] EXPORT_HEADERS={"order_id","employee_id","vendor","status","payment_status","items_total","delivery_fee","company_subsidy","employee_pays","created_at"};
    private List<String[]> exportRows(java.time.LocalDate from,java.time.LocalDate to,java.util.UUID departmentId,java.util.UUID vendorId){
        return db.query("""
            select o.id,o.employee_id,o.vendor_name,o.status,
                   case when o.status in ('CANCELLED','REJECTED') then 'NONE' else o.payment_status end payment_status,
                   round(o.items_total,2) items_total,round(o.delivery_fee,2) delivery_fee,round(o.company_subsidy,2) company_subsidy,round(o.employee_pays,2) employee_pays,o.created_at
            from ordering.orders o join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
            where o.tenant_id=? and o.status <> 'SHARED' and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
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
    @GetMapping("/orders.xlsx")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    ResponseEntity<byte[]> exportXlsx(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to,
                                      @RequestParam(required=false) java.util.UUID departmentId,@RequestParam(required=false) java.util.UUID vendorId) throws IOException {
        if(from!=null&&to!=null&&to.isBefore(from)) throw new IllegalArgumentException("End date must not be before start date");
        // The same writer as every other sheet, so a figure here is a figure there: numeric, two decimals, summable.
        return DuesReportController.workbook("Orders", EXPORT_HEADERS, exportRows(from,to,departmentId,vendorId), null,
                "mealflow-orders.xlsx");
    }
    /** One row per active employee: what the company spent on them, what they paid themselves, and when they last ate. */
    private static final String[] CONSUMPTION_HEADERS={"employee","department","orders","total","company_subsidy","employee_pays","last_order"};
    @GetMapping("/consumption.xlsx")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','FINANCE_ADMIN')")
    ResponseEntity<byte[]> consumptionXlsx(@RequestParam(required=false) java.time.LocalDate from,@RequestParam(required=false) java.time.LocalDate to,
                                           @RequestParam(required=false) java.util.UUID departmentId) throws IOException {
        if(from!=null&&to!=null&&to.isBefore(from)) throw new IllegalArgumentException("End date must not be before start date");
        List<String[]> rows=db.query("""
            select e.full_name,coalesce(d.name,'-') department,count(o.id)::text orders,
            round(coalesce(sum(o.items_total+o.delivery_fee),0),2)::text total,round(coalesce(sum(o.company_subsidy),0),2)::text subsidy,
            round(coalesce(sum(o.employee_pays),0),2)::text pays,coalesce(max(o.created_at)::text,'-') last_order
            from company.employees e left join company.departments d on d.id=e.department_id and d.tenant_id=e.tenant_id
            left join ordering.orders o on o.employee_id=e.id and o.tenant_id=e.tenant_id and o.status not in ('CANCELLED','REJECTED','SHARED')
              and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date>=?) and (?::date is null or (o.created_at at time zone 'Africa/Cairo')::date<=?)
            where e.tenant_id=? and e.active and (?::uuid is null or e.department_id=?)
            group by e.full_name,d.name order by coalesce(sum(o.items_total+o.delivery_fee),0) desc,e.full_name
            """,(rs,n)->new String[]{rs.getString("full_name"),rs.getString("department"),rs.getString("orders"),rs.getString("total"),
            rs.getString("subsidy"),rs.getString("pays"),rs.getString("last_order")},
            from,from,to,to,TenantContext.require(),departmentId,departmentId);
        double total=0,subsidy=0,pays=0;
        for(String[] data:rows){
            try{total+=Double.parseDouble(data[3]);subsidy+=Double.parseDouble(data[4]);pays+=Double.parseDouble(data[5]);}catch(NumberFormatException ignored){}
        }
        String[] totals={"total","","",String.format(java.util.Locale.ROOT,"%.2f",total),
                String.format(java.util.Locale.ROOT,"%.2f",subsidy),String.format(java.util.Locale.ROOT,"%.2f",pays),""};
        return DuesReportController.workbook("Consumption", CONSUMPTION_HEADERS, rows, totals, "mealflow-consumption.xlsx");
    }
}
