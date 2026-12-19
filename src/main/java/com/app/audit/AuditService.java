package com.app.audit;

import com.app.shared.TenantContext;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
    private final JdbcTemplate db;
    public AuditService(JdbcTemplate db) { this.db=db; }
    public void record(UUID actorId,String action,String resourceType,String resourceId,String jsonDetails) {
        db.update("insert into audit_log(id,tenant_id,actor_id,action,resource_type,resource_id,details) values(?,?,?,?,?,?,cast(? as jsonb))",
            UUID.randomUUID(),TenantContext.require(),actorId,action,resourceType,resourceId,
            jsonDetails==null||jsonDetails.isBlank()?"{}":jsonDetails);
    }
}
