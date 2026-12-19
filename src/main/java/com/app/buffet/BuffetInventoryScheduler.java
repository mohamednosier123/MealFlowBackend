package com.app.buffet;

import com.app.inventory.application.InventoryService;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class BuffetInventoryScheduler {
    private final JdbcTemplate db;
    private final InventoryService inventory;
    BuffetInventoryScheduler(JdbcTemplate db,InventoryService inventory){this.db=db;this.inventory=inventory;}

    @Scheduled(fixedDelayString="${app.buffet.inventory.poll-ms:60000}")
    @Transactional
    void commitEndedBuffets(){
        List<Object[]> due=db.query("""
            select r.id,r.tenant_id,r.inventory_reservation_id
            from buffet_reservations r join buffet_sessions s on s.id=r.session_id and s.tenant_id=r.tenant_id
            where r.status='CONFIRMED' and s.ends_at<=now()
            order by s.ends_at
            limit 50 for update of r skip locked
            """,(rs,n)->new Object[]{rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class)});
        for(Object[] row:due){
            UUID reservation=(UUID)row[0],tenant=(UUID)row[1],inventoryId=(UUID)row[2];
            if(inventoryId!=null) inventory.commit(tenant,inventoryId);
            db.update("update buffet_reservations set status='COMPLETED' where tenant_id=? and id=? and status='CONFIRMED'",tenant,reservation);
        }
        db.update("update buffet_sessions set status='CLOSED',updated_at=now() where status='OPEN' and ends_at<=now()");
    }
}
