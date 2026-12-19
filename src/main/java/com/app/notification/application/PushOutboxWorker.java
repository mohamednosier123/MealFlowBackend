package com.app.notification.application;

import com.app.notification.domain.Device;
import com.app.notification.domain.DeviceRepository;
import com.app.notification.domain.PushSender;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class PushOutboxWorker {
    private record Pending(UUID id,UUID tenantId,UUID employeeId,String title,String body,String data,int attempts){}
    private final JdbcTemplate db;
    private final DeviceRepository devices;
    private final PushSender push;
    private final ObjectMapper mapper;
    PushOutboxWorker(JdbcTemplate db,DeviceRepository devices,PushSender push,ObjectMapper mapper){
        this.db=db;this.devices=devices;this.push=push;this.mapper=mapper;
    }

    @Scheduled(fixedDelayString="${app.push.outbox.poll-ms:5000}")
    void dispatch(){
        List<Pending> batch=db.query("""
            select id,tenant_id,employee_id,title,body,data::text,attempts from notification_push_outbox
            where (status='PENDING' and available_at<=now())
               or (status='PROCESSING' and claimed_at<now()-interval '3 minutes')
            order by created_at limit 100
            """,(rs,n)->new Pending(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getObject(3,UUID.class),
                rs.getString(4),rs.getString(5),rs.getString(6),rs.getInt(7)));
        for(Pending p:batch){
            int claimed=db.update("""
                update notification_push_outbox set status='PROCESSING',claimed_at=now()
                where id=? and ((status='PENDING' and available_at<=now()) or (status='PROCESSING' and claimed_at<now()-interval '3 minutes'))
                """,p.id());
            if(claimed==0) continue;
            try{
                List<Device> targets=devices.findByEmployees(p.tenantId(),List.of(p.employeeId()));
                if(!targets.isEmpty()){
                    Map<String,String> data=mapper.readValue(p.data(),new TypeReference<Map<String,String>>(){});
                    push.send(targets,p.title(),p.body(),data);
                }
                db.update("update notification_push_outbox set status='SENT',sent_at=now(),last_error=null where id=?",p.id());
            }catch(Exception ex){
                int attempts=p.attempts()+1;
                String status=attempts>=8?"FAILED":"PENDING";
                int delay=Math.min(120,1<<Math.min(attempts,7));
                String message=String.valueOf(ex.getMessage());
                db.update("update notification_push_outbox set status=?,attempts=?,available_at=now()+(? * interval '1 minute'),last_error=? where id=?",
                    status,attempts,delay,message.substring(0,Math.min(900,message.length())),p.id());
            }
        }
    }

    @Scheduled(cron="0 10 4 * * *")
    void purgeHistory(){
        db.update("delete from notification_push_outbox where status in ('SENT','FAILED') and created_at<now()-interval '30 days'");
    }
}
