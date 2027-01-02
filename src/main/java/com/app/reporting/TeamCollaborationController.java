package com.app.reporting;

import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.*;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class TeamCollaborationController {
    private final JdbcTemplate db;
    private final com.app.audit.AuditService audit;
    private final ObjectMapper mapper;
    TeamCollaborationController(JdbcTemplate db, com.app.audit.AuditService audit,ObjectMapper mapper){this.db=db;this.audit=audit;this.mapper=mapper;}
    record CreatePoll(@NotNull UUID vendorId,@NotBlank @Size(max=180) String title,@NotEmpty List<@NotBlank String> options,@NotNull OffsetDateTime closesAt){}
    record OptionView(String id,String text){}
    record VoterView(UUID employeeId,String name,OffsetDateTime at){}
    record OptionResult(String optionId,String text,long votes,double percent,List<VoterView> voters){}
    record PollView(UUID id,UUID vendorId,String title,List<OptionView> options,OffsetDateTime closesAt,String status,
                    long totalVotes,List<OptionResult> results,String myVoteOptionId){}
    record VoteRequest(@NotBlank String optionId){}

    /** A driver reads the polls and votes in them, but does not put one to the company in his own name. */
    @PostMapping("/team-polls") @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("!hasRole('DRIVER')")
    PollView create(@Valid @RequestBody CreatePoll r){
        UUID tenant=TenantContext.require(); UUID actor=actor(); UUID id=UUID.randomUUID();
        if(db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and id=?",Integer.class,tenant,r.vendorId())==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Vendor not found");
        if(!r.closesAt().isAfter(OffsetDateTime.now())) throw new IllegalArgumentException("Poll closing time must be in the future");
        // One open poll per person: a poll notifies the whole company, so nobody gets to flood it.
        Integer open=db.queryForObject("select count(*) from team_polls where tenant_id=? and created_by=? and closes_at>now() and status='OPEN'",Integer.class,tenant,actor);
        if(open!=null&&open>0) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"POLL_ALREADY_OPEN: wait for your open poll to end, or ask an administrator to close it");
        List<OptionView> opts=new ArrayList<>();
        for(String text:r.options().stream().filter(t->t!=null&&!t.isBlank()).map(String::trim).distinct().limit(20).toList())
            opts.add(new OptionView(UUID.randomUUID().toString(),text));
        if(opts.size()<2) throw new IllegalArgumentException("At least two distinct options are required");
        db.update("insert into team_polls(id,tenant_id,created_by,vendor_id,title,options,closes_at) values(?,?,?,?,?,cast(? as jsonb),?)",
            id,tenant,actor,r.vendorId(),r.title(),writeOptions(opts),r.closesAt());
        audit.record(actor, "TEAM_POLL_CREATED", "TEAM_POLL", id.toString(), "{}");
        return poll(id);
    }

    /** Every poll with its running result: a poll nobody can see the score of is a poll nobody answers. */
    @GetMapping("/team-polls") List<PollView> list(){ return polls(); }

    @GetMapping("/team-polls/{id}/results")
    PollView results(@PathVariable UUID id){ return poll(id); }

    /** Closing early is the administrator's call; closing twice is not an error, it is already closed. */
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    @PostMapping("/team-polls/{id}/close") @ResponseStatus(HttpStatus.NO_CONTENT)
    void close(@PathVariable UUID id){
        UUID tenant=TenantContext.require();
        Integer exists=db.queryForObject("select count(*) from team_polls where tenant_id=? and id=?",Integer.class,tenant,id);
        if(exists==null||exists==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        int changed=db.update("update team_polls set status='CLOSED' where tenant_id=? and id=? and status='OPEN'",tenant,id);
        if(changed>0) audit.record(actor(),"TEAM_POLL_CLOSED","TEAM_POLL",id.toString(),"{}");
    }

    @PostMapping("/team-polls/{id}/vote") @ResponseStatus(HttpStatus.NO_CONTENT)
    void vote(@PathVariable UUID id,@Valid @RequestBody VoteRequest r){
        UUID tenant=TenantContext.require();
        PollView poll=poll(id);
        if(!"OPEN".equals(poll.status())||!poll.closesAt().isAfter(OffsetDateTime.now()))
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"POLL_CLOSED: voting is closed");
        OptionView chosen=poll.options().stream().filter(o->o.id().equals(r.optionId())).findFirst()
            .orElseThrow(()->new IllegalArgumentException("Unknown poll option"));
        UUID user=actor();
        UUID employee=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,user).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"Employee profile required"));
        db.update("insert into team_poll_votes(id,tenant_id,poll_id,employee_id,option_id) values(?,?,?,?,?) on conflict(tenant_id,poll_id,employee_id) do update set option_id=excluded.option_id,created_at=now()",
            UUID.randomUUID(),tenant, id,employee,chosen.id());
        audit.record(user,"TEAM_POLL_VOTED","TEAM_POLL",id.toString(),"{}");
    }

    private List<PollView> polls(){
        UUID tenant=TenantContext.require();
        return db.query("select id from team_polls where tenant_id=? order by created_at desc",(rs,n)->rs.getObject(1,UUID.class),tenant)
            .stream().map(this::poll).toList();
    }

    private PollView poll(UUID id){
        UUID tenant=TenantContext.require();
        record Row(UUID id,UUID vendorId,String title,String options,OffsetDateTime closesAt,String status){}
        Row row=db.query("select id,vendor_id,title,options::text,closes_at,case when closes_at<=now() then 'CLOSED' else status end "
            + "from team_polls where tenant_id=? and id=?",(rs,n)->new Row(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),
                rs.getString(4),rs.getObject(5,OffsetDateTime.class),rs.getString(6)),tenant,id).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        List<OptionView> options=parse(row.options());
        record Ballot(UUID pollId,String optionId,UUID employeeId,String name,OffsetDateTime at){}
        List<Ballot> ballots=db.query("select v.poll_id,v.option_id,v.employee_id,coalesce(e.full_name,'-'),v.created_at "
            + "from team_poll_votes v left join company.employees e on e.id=v.employee_id and e.tenant_id=v.tenant_id where v.tenant_id=? and v.poll_id=?",
            (rs,n)->new Ballot(rs.getObject(1,UUID.class),rs.getString(2),rs.getObject(3,UUID.class),rs.getString(4),rs.getObject(5,OffsetDateTime.class)),tenant,id);
        boolean showVoters=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
            .anyMatch(a->a.getAuthority().equals("ROLE_COMPANY_ADMIN")||a.getAuthority().equals("ROLE_SUPER_ADMIN"));
        long total=ballots.size();
        List<OptionResult> results=new ArrayList<>();
        for(OptionView o:options){
            List<Ballot> mine=ballots.stream().filter(b->o.id().equals(b.optionId())).toList();
            double percent=total==0?0:Math.round(mine.size()*1000.0/total)/10.0;
            results.add(new OptionResult(o.id(),o.text(),mine.size(),percent,
                showVoters?mine.stream().map(b->new VoterView(b.employeeId(),b.name(),b.at())).toList():List.of()));
        }
        UUID employee=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,actor()).stream().findFirst().orElse(null);
        String myVote=ballots.stream().filter(b->b.employeeId()!=null&&b.employeeId().equals(employee)).map(Ballot::optionId).findFirst().orElse(null);
        return new PollView(row.id(),row.vendorId(),row.title(),options,row.closesAt(),row.status(),total,results,myVote);
    }

    record CreateRecurring(@NotNull UUID vendorId,@NotBlank String scheduleKind,@NotEmpty List<Integer> daysOfWeek,
        @NotBlank String localTime,@NotBlank String orderPayload){}
    record RecurringView(UUID id,UUID vendorId,String scheduleKind,List<Integer> daysOfWeek,String localTime,
        String orderPayload,boolean active,OffsetDateTime nextRunAt){}
    /** A recurring order runs for the whole company, so only an administrator or the office boy schedules one. */
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','OFFICE_PROVIDER')")
    @PostMapping("/recurring-orders") @ResponseStatus(HttpStatus.CREATED)
    RecurringView createRecurring(@Valid @RequestBody CreateRecurring r){
        if(!List.of("DAILY","WEEKLY").contains(r.scheduleKind())) throw new IllegalArgumentException("scheduleKind must be DAILY or WEEKLY");
        if(r.daysOfWeek().stream().anyMatch(d->d<1||d>7)) throw new IllegalArgumentException("daysOfWeek must use ISO values 1..7");
        java.time.LocalTime time=java.time.LocalTime.parse(r.localTime());
        UUID tenant=TenantContext.require(),employee=employeeId(tenant);
        if(db.queryForObject("select count(*) from vendor.vendors where tenant_id=? and id=?",Integer.class,tenant,r.vendorId())==0)
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Vendor not found");
        validatePayload(tenant,r.vendorId(),r.orderPayload());
        UUID id=UUID.randomUUID();
        db.update("insert into recurring_orders(id,tenant_id,employee_id,vendor_id,schedule_kind,days_of_week,local_time,order_payload,next_run_at) values(?,?,?,?,?,cast(? as integer[]),?,cast(? as jsonb),?)",
            id,tenant,employee,r.vendorId(),r.scheduleKind(),"{"+r.daysOfWeek().stream().map(String::valueOf).reduce((a,b)->a+","+b).orElse("")+"}",time,r.orderPayload(),nextRun(r.scheduleKind(),r.daysOfWeek(),time));
        audit.record(actor(),"RECURRING_ORDER_CREATED","RECURRING_ORDER",id.toString(),"{}");
        return recurring(id);
    }
    /** A recurring order is a promise the scheduler keeps later, so its payload has to be a real order today. */
    private void validatePayload(UUID tenant,UUID vendorId,String payload){
        tools.jackson.databind.JsonNode root;
        try{ root=mapper.readTree(payload); }catch(Exception e){ throw new IllegalArgumentException("orderPayload must be valid JSON"); }
        if(root==null||!root.isObject()) throw new IllegalArgumentException("orderPayload must be a JSON object");
        tools.jackson.databind.JsonNode lines=root.path("lines");
        if(!lines.isArray()||lines.size()==0) throw new IllegalArgumentException("orderPayload.lines must be a non-empty array");
        List<UUID> itemIds=new java.util.ArrayList<>();
        for(tools.jackson.databind.JsonNode line:lines){
            if(!line.isObject()) throw new IllegalArgumentException("orderPayload.lines[] must be objects with itemId and quantity");
            UUID itemId;
            try{ itemId=UUID.fromString(line.path("itemId").asText("")); }
            catch(IllegalArgumentException e){ throw new IllegalArgumentException("orderPayload.lines[].itemId must be a UUID"); }
            int quantity=line.path("quantity").asInt(0);
            if(quantity<1||quantity>99) throw new IllegalArgumentException("orderPayload.lines[].quantity must be between 1 and 99");
            itemIds.add(itemId);
        }
        if(root.hasNonNull("note")&&root.get("note").asText().length()>300) throw new IllegalArgumentException("orderPayload.note must be at most 300 characters");
        String in=itemIds.stream().distinct().map(UUID::toString).reduce((a,b)->a+","+b).orElse("");
        Integer onMenu=db.queryForObject("select count(distinct id) from vendor.menu_items where tenant_id=? and vendor_id=? and id = any(string_to_array(?,',')::uuid[])",
            Integer.class,tenant,vendorId,in);
        if(onMenu==null||onMenu!=itemIds.stream().distinct().count())
            throw new IllegalArgumentException("orderPayload has items that are not on this vendor's menu");
    }

    @GetMapping("/recurring-orders") List<RecurringView> recurringOrders(){
        return db.query("select id,vendor_id,schedule_kind,days_of_week,local_time,order_payload::text,active,next_run_at from recurring_orders where tenant_id=? and employee_id=? order by created_at desc",
            (rs,n)->new RecurringView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),
                Arrays.stream((Integer[])rs.getArray(4).getArray()).toList(),rs.getString(5),rs.getString(6),rs.getBoolean(7),rs.getObject(8,OffsetDateTime.class)),
            TenantContext.require(),employeeId(TenantContext.require()));
    }
    @PostMapping("/recurring-orders/{id}/deactivate") @ResponseStatus(HttpStatus.NO_CONTENT)
    void deactivateRecurring(@PathVariable UUID id){
        int changed=db.update("update recurring_orders set active=false where tenant_id=? and employee_id=? and id=?",
            TenantContext.require(),employeeId(TenantContext.require()),id);
        if(changed==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        audit.record(actor(),"RECURRING_ORDER_DEACTIVATED","RECURRING_ORDER",id.toString(),"{}");
    }
    private RecurringView recurring(UUID id){
        return db.query("select id,vendor_id,schedule_kind,days_of_week,local_time,order_payload::text,active,next_run_at from recurring_orders where tenant_id=? and id=?",
            (rs,n)->new RecurringView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),
                Arrays.stream((Integer[])rs.getArray(4).getArray()).toList(),rs.getString(5),rs.getString(6),rs.getBoolean(7),rs.getObject(8,OffsetDateTime.class)),
            TenantContext.require(),id).stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
    }
    private OffsetDateTime nextRun(String kind,List<Integer> days,java.time.LocalTime time){
        java.time.ZoneId zone=java.time.ZoneId.of("Africa/Cairo");
        java.time.ZonedDateTime now=java.time.ZonedDateTime.now(zone);
        for(int offset=0;offset<=8;offset++){
            java.time.LocalDate date=now.toLocalDate().plusDays(offset);
            int dow=date.getDayOfWeek().getValue();
            if(kind.equals("DAILY") || days.contains(dow)){
                java.time.ZonedDateTime candidate=date.atTime(time).atZone(zone);
                if(candidate.isAfter(now)) return candidate.toOffsetDateTime();
            }
        }
        return now.plusDays(1).toOffsetDateTime();
    }
    private UUID employeeId(UUID tenant){
        return db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,actor()).stream().findFirst()
            .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"Employee profile required"));
    }

    private UUID actor(){return UUID.fromString(org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication().getName());}
    private String writeOptions(List<OptionView> options){
        try{return mapper.writeValueAsString(options);}catch(JacksonException ex){throw new IllegalArgumentException("Invalid poll options",ex);}
    }
    private List<OptionView> parse(String json){
        try{return mapper.readValue(json,new TypeReference<List<OptionView>>(){});}
        catch(JacksonException ex){throw new IllegalStateException("Stored poll options are invalid",ex);}
    }
}
