package com.app.audit;

import com.app.shared.TenantContext;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/audit")
class AuditController {
    private final JdbcTemplate db;
    AuditController(JdbcTemplate db){this.db=db;}
    record AuditView(UUID id,UUID actorId,String action,String resourceType,String resourceId,String details,OffsetDateTime createdAt){}
    @GetMapping @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    List<AuditView> list(@RequestParam(defaultValue="100") int limit,
                         @RequestParam(required=false) String action,
                         @RequestParam(required=false) String resourceType,
                         @RequestParam(required=false) OffsetDateTime from,
                         @RequestParam(required=false) OffsetDateTime to){
        if(from!=null&&to!=null&&to.isBefore(from)) throw new IllegalArgumentException("End date must not be before start date");
        int safe=Math.max(1,Math.min(limit,5000));
        return db.query("""
            select id,actor_id,action,resource_type,resource_id,details::text details,created_at
            from audit_log where tenant_id=? and (?::text is null or action ilike ('%' || ? || '%')) and (?::text is null or resource_type ilike ('%' || ? || '%'))
              and (?::timestamptz is null or created_at>=?) and (?::timestamptz is null or created_at<=?)
            order by created_at desc limit ?
            """,(rs,n)->new AuditView(rs.getObject("id",UUID.class),rs.getObject("actor_id",UUID.class),rs.getString("action"),
            rs.getString("resource_type"),rs.getString("resource_id"),rs.getString("details"),rs.getObject("created_at",OffsetDateTime.class)),
            TenantContext.require(),action,action,resourceType,resourceType,from,from,to,to,safe);
    }
    @GetMapping(value="/export.csv",produces="text/csv") @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    ResponseEntity<byte[]> export(@RequestParam(required=false) String action,@RequestParam(required=false) String resourceType,
                                  @RequestParam(required=false) OffsetDateTime from,@RequestParam(required=false) OffsetDateTime to){
        List<AuditView> rows=list(5000,action,resourceType,from,to);
        StringBuilder csv=new StringBuilder("id,actor_id,action,resource_type,resource_id,details,created_at\n");
        for(AuditView row:rows){
            Object[] values={row.id(),row.actorId(),row.action(),row.resourceType(),row.resourceId(),row.details(),row.createdAt()};
            for(int i=0;i<values.length;i++){if(i>0)csv.append(',');csv.append(escape(values[i]==null?"":values[i].toString()));}
            csv.append('\n');
        }
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=mealflow-audit.csv")
            .contentType(new MediaType("text","csv",StandardCharsets.UTF_8)).body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }
    private static String escape(String value){
        String v=value;
        if(!v.isEmpty()&&"=+-@\t\r".indexOf(v.charAt(0))>=0)v="'"+v;
        return "\""+v.replace("\"","\"\"")+"\"";
    }
}
