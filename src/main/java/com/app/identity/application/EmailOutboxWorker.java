package com.app.identity.application;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix="app.mail",name="enabled",havingValue="true")
class EmailOutboxWorker {
    private record Email(UUID id,String recipient,String template,String payload,int attempts){}
    private final JdbcTemplate db;
    private final JavaMailSender mail;
    private final ObjectMapper mapper;
    private final String from;

    EmailOutboxWorker(JdbcTemplate db,JavaMailSender mail,ObjectMapper mapper,
                      @org.springframework.beans.factory.annotation.Value("${app.mail.from:no-reply@mealflow.local}") String from){
        this.db=db;this.mail=mail;this.mapper=mapper;this.from=from;
    }

    @Scheduled(fixedDelayString="${app.mail.poll-ms:15000}")
    void dispatch(){
        List<Email> batch=db.query("""
            select id,recipient,template,payload::text,attempts from identity.email_outbox
            where ((status='PENDING' and available_at<=now()) or (status='PROCESSING' and claimed_at<now()-interval '5 minutes'))
            order by created_at limit 20
            """,(rs,n)->new Email(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),rs.getString(4),rs.getInt(5)));
        for(Email e:batch){
            int claimed=db.update("update identity.email_outbox set status='PROCESSING',claimed_at=now() where id=? and (status='PENDING' or (status='PROCESSING' and claimed_at<now()-interval '5 minutes'))",e.id());
            if(claimed==0) continue;
            try{
                if(!"PASSWORD_RESET".equals(e.template())) throw new IllegalArgumentException("Unsupported email template");
                JsonNode payload=mapper.readTree(e.payload());
                String token=payload.path("token").asText();
                SimpleMailMessage message=new SimpleMailMessage();
                message.setFrom(from);message.setTo(e.recipient());message.setSubject("MealFlow password reset");
                message.setText("Use this one-time reset code in MealFlow:\n\n"+token+
                    "\n\nIt expires in 30 minutes. If you did not request this, ignore this email.");
                mail.send(message);
                db.update("update identity.email_outbox set status='SENT',sent_at=now(),last_error=null,payload='{}'::jsonb where id=?",e.id());
            }catch(Exception ex){
                int attempts=e.attempts()+1;
                String status=attempts>=8?"FAILED":"PENDING";
                int delay=Math.min(360,1<<Math.min(attempts,8));
                db.update("update identity.email_outbox set status=?,attempts=?,available_at=now()+(? * interval '1 minute'),last_error=? where id=?",
                    status,attempts,delay,String.valueOf(ex.getMessage()).substring(0,Math.min(900,String.valueOf(ex.getMessage()).length())),e.id());
            }
        }
    }
}
