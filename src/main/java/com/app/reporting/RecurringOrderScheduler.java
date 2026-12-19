package com.app.reporting;

import com.app.ordering.OrderLineInput;
import com.app.ordering.OrderingApi;
import com.app.ordering.PlaceOrderCommand;
import com.app.shared.TenantContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class RecurringOrderScheduler {
    private final JdbcTemplate db;
    private final OrderingApi ordering;
    private final ObjectMapper mapper;
    RecurringOrderScheduler(JdbcTemplate db,OrderingApi ordering,ObjectMapper mapper){this.db=db;this.ordering=ordering;this.mapper=mapper;}

    record Due(UUID id,UUID tenantId,UUID employeeId,UUID vendorId,String scheduleKind,Integer[] days,
        LocalTime localTime,String payload,OffsetDateTime nextRunAt){}

    @Scheduled(fixedDelayString="${app.recurring-orders.poll-ms:60000}")
    public void runDueOrders(){
        List<Due> due=db.query("""
            select id,tenant_id,employee_id,vendor_id,schedule_kind,days_of_week,local_time,order_payload::text,next_run_at
            from recurring_orders where active=true and next_run_at<=now() and (claimed_until is null or claimed_until<=now())
            order by next_run_at limit 50
            """,(rs,n)->new Due(rs.getObject("id",UUID.class),rs.getObject("tenant_id",UUID.class),
                rs.getObject("employee_id",UUID.class),rs.getObject("vendor_id",UUID.class),rs.getString("schedule_kind"),
                (Integer[])rs.getArray("days_of_week").getArray(),rs.getObject("local_time",LocalTime.class),
                rs.getString("order_payload"),rs.getObject("next_run_at",OffsetDateTime.class)));
        for(Due d:due){
            int claimed=db.update("update recurring_orders set claimed_until=now()+interval '10 minutes' where id=? and active=true and next_run_at=? and next_run_at<=now() and (claimed_until is null or claimed_until<=now())",d.id(),d.nextRunAt());
            if(claimed==0) continue;
            try{
                TenantContext.set(d.tenantId());
                JsonNode payload=mapper.readTree(d.payload());
                List<OrderLineInput> lines=new ArrayList<>();
                for(JsonNode line:payload.path("lines")){
                    lines.add(new OrderLineInput(UUID.fromString(line.path("itemId").asText()),line.path("quantity").asInt()));
                }
                if(lines.isEmpty()) throw new IllegalArgumentException("Recurring order has no lines");
                PlaceOrderCommand command=new PlaceOrderCommand(d.vendorId(),lines,payload.path("note").asText(null));
                String key="recurring:"+d.id()+":"+d.nextRunAt().atZoneSameInstant(ZoneId.of("Africa/Cairo")).toLocalDateTime();
                ordering.placeOrder(d.tenantId(),d.employeeId(),command,key);
                OffsetDateTime next=nextRun(d);
                db.update("update recurring_orders set last_run_at=now(),next_run_at=?,claimed_until=null where id=?",next,d.id());
            }catch(Exception ex){
                // The claim expires in 10 minutes; retry with the same scheduled-slot idempotency key.
            }finally{TenantContext.clear();}
        }
    }
    private OffsetDateTime nextRun(Due d){
        ZoneId zone=ZoneId.of("Africa/Cairo"); ZonedDateTime now=ZonedDateTime.now(zone);
        List<Integer> days=Arrays.asList(d.days());
        for(int i=1;i<=8;i++){
            LocalDate date=now.toLocalDate().plusDays(i);
            if(d.scheduleKind().equals("DAILY")||days.contains(date.getDayOfWeek().getValue()))
                return date.atTime(d.localTime()).atZone(zone).toOffsetDateTime();
        }
        return now.plusDays(1).toOffsetDateTime();
    }
}
