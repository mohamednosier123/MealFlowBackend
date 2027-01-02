package com.app.delivery;

import com.app.company.CompanyApi;
import com.app.ordering.OrderView;
import com.app.ordering.OrderingApi;
import com.app.shared.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class DeliveryController {
    private final JdbcTemplate db;
    private final OrderingApi orders;
    private final CompanyApi company;
    private final com.app.audit.AuditService audit;
    private final double speedKmh;
    private final RouteEtaClient routes;
    private final org.springframework.context.ApplicationEventPublisher publisher;
    DeliveryController(JdbcTemplate db,OrderingApi orders,CompanyApi company,com.app.audit.AuditService audit,RouteEtaClient routes,
                       org.springframework.context.ApplicationEventPublisher publisher,
                       @org.springframework.beans.factory.annotation.Value("${app.delivery.average-speed-kmh:25}") double speedKmh){
        this.db=db;this.orders=orders;this.company=company;this.audit=audit;this.routes=routes;this.publisher=publisher;this.speedKmh=speedKmh;
    }

    record DestinationRequest(@NotNull @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal latitude,
        @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal longitude,@Size(max=200) String label){}
    record DestinationView(BigDecimal latitude,BigDecimal longitude,String label){}

    @PutMapping("/company/delivery-destination")
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    DestinationView setDestination(@Valid @RequestBody DestinationRequest r){
        db.update("insert into delivery_destinations(tenant_id,latitude,longitude,label) values(?,?,?,?) on conflict(tenant_id) do update set latitude=excluded.latitude,longitude=excluded.longitude,label=excluded.label,updated_at=now()",
            TenantContext.require(),r.latitude(),r.longitude(),r.label());
        return new DestinationView(r.latitude(),r.longitude(),r.label());
    }

    @GetMapping("/company/delivery-destination")
    DestinationView destination(){
        return db.query("select latitude,longitude,label from delivery_destinations where tenant_id=?",(rs,n)->new DestinationView(rs.getBigDecimal(1),rs.getBigDecimal(2),rs.getString(3)),TenantContext.require())
            .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"No delivery destination set"));
    }

    record DestinationStatus(boolean configured,BigDecimal latitude,BigDecimal longitude,String label,String message){}

    /** Without the office pin the driver's tracking has nowhere to point, so the admin gets a plain answer instead of an empty map. */
    @GetMapping("/company/delivery-destination/status")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN')")
    DestinationStatus destinationStatus(){
        return db.query("select latitude,longitude,label from delivery_destinations where tenant_id=?",
                (rs,n)->new DestinationStatus(true,rs.getBigDecimal(1),rs.getBigDecimal(2),rs.getString(3),null),TenantContext.require())
            .stream().findFirst().orElse(new DestinationStatus(false,null,null,null,"حدد موقع المكتب عشان تتبع المندوب يشتغل"));
    }

    record AssignRequest(@NotNull UUID driverUserId,OffsetDateTime estimatedAt){}
    record DriverLocationRequest(@NotNull @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal latitude,
        @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal longitude,@PositiveOrZero Double accuracyMeters){}
    record StatusRequest(@NotBlank String status){}
    record TrackingView(UUID id,UUID orderId,String status,OffsetDateTime estimatedAt,BigDecimal latitude,
        BigDecimal longitude,Double accuracyMeters,OffsetDateTime lastLocationAt,Integer etaMinutes,Integer distanceMeters,String etaSource,
        String driverName,List<EventView> events,List<PointView> path,DestinationView destination){
        TrackingView(UUID id,UUID orderId,String status,OffsetDateTime estimatedAt,BigDecimal latitude,BigDecimal longitude,Double accuracyMeters,
            OffsetDateTime lastLocationAt,Integer etaMinutes,Integer distanceMeters,String etaSource){
            this(id,orderId,status,estimatedAt,latitude,longitude,accuracyMeters,lastLocationAt,etaMinutes,distanceMeters,etaSource,null,List.of(),List.of(),null);
        }
    }
    record EventView(String status,OffsetDateTime at){}
    record PointView(BigDecimal latitude,BigDecimal longitude,OffsetDateTime at){}
    // The driver may not read the order itself, so what he needs to do the job travels with the delivery.
    record DriverDeliveryView(UUID id,UUID orderId,String status,OffsetDateTime estimatedAt,OffsetDateTime updatedAt,
                              String vendorName,String employeeName,String deliveryLabel){}

    @PostMapping("/orders/{orderId}/delivery/assign")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','VENDOR_MANAGER')")
    @org.springframework.transaction.annotation.Transactional
    TrackingView assign(@PathVariable UUID orderId,@Valid @RequestBody AssignRequest r,@AuthenticationPrincipal Jwt jwt,org.springframework.security.core.Authentication auth){
        UUID tenant=TenantContext.require();
        OrderView order=orders.findOrder(tenant,orderId).orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        boolean companyAdmin=auth.getAuthorities().stream().anyMatch(a->a.getAuthority().equals("ROLE_COMPANY_ADMIN"));
        if(!companyAdmin){
            UUID employeeId=db.query("select id from company.employees where tenant_id=? and user_id=?",
                (rs,n)->rs.getObject(1,UUID.class),tenant,UUID.fromString(jwt.getSubject())).stream().findFirst()
                .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"No employee record"));
            Integer manages=db.queryForObject("select count(*) from vendor.vendor_managers where tenant_id=? and employee_id=? and vendor_id=?",
                Integer.class,tenant,employeeId,order.vendorId());
            if(manages==null||manages==0)
                throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"This order is not from a restaurant you manage");
        }
        if(order.status()!=com.app.ordering.OrderStatus.READY)
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Order is not ready for delivery assignment");
        Integer driverExists=db.queryForObject("select count(*) from identity.users u join identity.user_roles ur on ur.user_id=u.id where u.id=? and u.tenant_id=? and u.active=true and ur.role='DRIVER'",
            Integer.class,r.driverUserId(),tenant);
        if(driverExists==null||driverExists==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"Driver account not found in this company");
        UUID id=db.query("select id from delivery_assignments where tenant_id=? and order_id=?",
            (rs,n)->rs.getObject(1,UUID.class),tenant,orderId).stream().findFirst().orElse(UUID.randomUUID());
        db.update("""
            insert into delivery_assignments(id,tenant_id,order_id,driver_user_id,status,estimated_at)
            values(?,?,?,?, 'ASSIGNED',?)
            on conflict(tenant_id,order_id) do update set driver_user_id=excluded.driver_user_id,status='ASSIGNED',
            estimated_at=excluded.estimated_at,updated_at=now()
            """,id,tenant,orderId,r.driverUserId(),r.estimatedAt());
        db.update("insert into delivery_events(id,tenant_id,delivery_id,status,by_user) values(?,?,?,?,?)",UUID.randomUUID(),tenant,id,"ASSIGNED",UUID.fromString(jwt.getSubject()));
        audit.record(UUID.fromString(jwt.getSubject()),"DELIVERY_ASSIGNED","DELIVERY",id.toString(),"{}");
        if(db.queryForObject("select count(*) from delivery_destinations where tenant_id=?",Integer.class,tenant)==0) noticeOfficeLocationMissing(tenant);
        // The driver is the one who has to move: the assignment was written and nobody told him, so his bell stayed empty.
        UUID driverEmployee=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
            (rs,n)->rs.getObject(1,UUID.class),tenant,r.driverUserId()).stream().findFirst().orElse(null);
        if(driverEmployee==null){
            // A driver account without an employee row still has to hear about his work: the notice is addressed to the
            // delivery, and the app reads it by the person behind the login.
            driverEmployee=db.query("select id from company.employees where tenant_id=? and user_id=?",
                (rs,n)->rs.getObject(1,UUID.class),tenant,r.driverUserId()).stream().findFirst().orElse(null);
        }
        if(driverEmployee!=null){
            String where=order.vendorName()==null?"":order.vendorName();
            java.util.Map<String,String> params=new java.util.HashMap<>();
            params.put("t_en","A delivery is waiting for you"); params.put("t_ar","فيه توصيلة مستنياك");
            params.put("b_en",where.isBlank()?"Open your deliveries for the details":"Pick it up from "+where);
            params.put("b_ar",where.isBlank()?"افتح توصيلاتك تشوف التفاصيل":"هتستلمها من "+where);
            publisher.publishEvent(new com.app.office.OfficeNotification(tenant,List.of(driverEmployee),params,
                    "DELIVERY",orderId.toString(),"DELIVERY_ASSIGNED",UUID.fromString(jwt.getSubject())));
        }
        return tracking(orderId,jwt);
    }

    /** One notice a day to the people who can fix it, not a new one on every assignment. */
    private void noticeOfficeLocationMissing(UUID tenant){
        Integer recent=db.queryForObject("select count(*) from notification.notifications where tenant_id=? and type='OFFICE_LOCATION_MISSING' and created_at>now()-interval '24 hours'",Integer.class,tenant);
        if(recent!=null&&recent>0) return;
        List<UUID> admins=db.query("select e.id from company.employees e join identity.user_roles ur on ur.user_id=e.user_id where e.tenant_id=? and e.active and ur.role='COMPANY_ADMIN'",
            (rs,n)->rs.getObject(1,UUID.class),tenant);
        publisher.publishEvent(new OfficeLocationMissing(tenant,admins));
    }

    @PostMapping("/driver/deliveries/{deliveryId}/location")
    @PreAuthorize("hasRole('DRIVER')")
    @org.springframework.transaction.annotation.Transactional
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void updateLocation(@PathVariable UUID deliveryId,@Valid @RequestBody DriverLocationRequest r,@AuthenticationPrincipal Jwt jwt){
        UUID tenant=TenantContext.require(),driver=UUID.fromString(jwt.getSubject());
        int updated=db.update("update delivery_assignments set latitude=?,longitude=?,accuracy_meters=?,last_location_at=now(),updated_at=now() where tenant_id=? and id=? and driver_user_id=? and status in ('ASSIGNED','PICKED_UP','EN_ROUTE','ARRIVED')",
            r.latitude(),r.longitude(),r.accuracyMeters(),tenant,deliveryId,driver);
        if(updated==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Active delivery not found");
        db.update("insert into delivery_location_history(id,tenant_id,delivery_id,latitude,longitude,accuracy_meters) values(?,?,?,?,?,?)",
            UUID.randomUUID(),tenant,deliveryId,r.latitude(),r.longitude(),r.accuracyMeters());
        // every position refreshes the estimated arrival, so the employee sees a live "about N minutes"
        db.query("select latitude,longitude from delivery_destinations where tenant_id=?",(rs,n)->new double[]{rs.getDouble(1),rs.getDouble(2)},tenant).stream().findFirst().ifPresent(d->{
            double lat=r.latitude().doubleValue(),lon=r.longitude().doubleValue();
            // ask the routing provider at most once a minute, and only after the driver moved 200 m: the phone sends positions far more often
            var last=db.query("select route_at is not null and route_at > now()-interval '60 seconds', route_lat, route_lon from delivery_assignments where tenant_id=? and id=?",
                (rs,n)->new Object[]{rs.getBoolean(1),rs.getBigDecimal(2),rs.getBigDecimal(3)},tenant,deliveryId).stream().findFirst().orElse(null);
            boolean recent=last!=null&&(Boolean)last[0];
            boolean moved=last==null||last[1]==null||EtaCalculator.straightLineMeters(((BigDecimal)last[1]).doubleValue(),((BigDecimal)last[2]).doubleValue(),lat,lon)>200;
            EtaCalculator.Eta eta=null;
            if(!recent||moved) {
                var viaRoad=routes.route(lat,lon,d[0],d[1]);
                if(viaRoad.isPresent()) {
                    eta=viaRoad.get();
                    db.update("update delivery_assignments set route_eta_minutes=?,route_distance_m=?,route_at=now(),route_lat=?,route_lon=? where tenant_id=? and id=?",
                        eta.minutes(),eta.distanceMeters(),r.latitude(),r.longitude(),tenant,deliveryId);
                }
            }
            if(eta==null) eta=EtaCalculator.estimate(lat,lon,d[0],d[1],speedKmh);
            db.update("update delivery_assignments set estimated_at=now()+(?*interval '1 minute') where tenant_id=? and id=?",eta.minutes(),tenant,deliveryId);
        });
    }

    @PostMapping("/driver/deliveries/{deliveryId}/status")
    @PreAuthorize("hasRole('DRIVER')")
    @org.springframework.transaction.annotation.Transactional
    TrackingView driverStatus(@PathVariable UUID deliveryId,@Valid @RequestBody StatusRequest r,@AuthenticationPrincipal Jwt jwt){
        // The app may hold the order and the delivery and send either one; the driver's press must not fail because of
        // which of the two it passed. Case is normalised for the same reason: "picked_up" is the same press.
        String wanted=r.status()==null?"":r.status().trim().toUpperCase(java.util.Locale.ROOT);
        if(!List.of("PICKED_UP","EN_ROUTE","ARRIVED","DELIVERED","FAILED").contains(wanted))
            throw new IllegalArgumentException("Invalid delivery status: "+r.status());
        UUID tenant=TenantContext.require(),driver=UUID.fromString(jwt.getSubject());
        UUID id=deliveryId;
        String current=db.query("select status from delivery_assignments where tenant_id=? and id=? and driver_user_id=?",
            (rs,n)->rs.getString(1),tenant,id,driver).stream().findFirst().orElse(null);
        if(current==null){
            // It was not a delivery id of his. If it is the order id, the delivery is still his to move.
            id=db.query("select id from delivery_assignments where tenant_id=? and order_id=? and driver_user_id=?",
                (rs,n)->rs.getObject(1,UUID.class),tenant,deliveryId,driver).stream().findFirst().orElse(null);
            if(id==null){
                Integer mineAsOrder=db.queryForObject("select count(*) from ordering.orders where tenant_id=? and id=?",Integer.class,tenant,deliveryId);
                Integer elsewhere=db.queryForObject("select count(*) from delivery_assignments where tenant_id=? and order_id=?",Integer.class,tenant,deliveryId);
                if(mineAsOrder!=null&&mineAsOrder>0&&elsewhere!=null&&elsewhere>0)
                    throw new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"DELIVERY_OF_ANOTHER_DRIVER: this order's delivery is assigned to a different driver");
                if(mineAsOrder!=null&&mineAsOrder>0)
                    throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"DELIVERY_NOT_ASSIGNED_YET: no driver has this order yet");
                throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"DELIVERY_NOT_FOUND: neither a delivery nor an order of yours");
            }
            deliveryId=id;
            current=db.query("select status from delivery_assignments where tenant_id=? and id=? and driver_user_id=?",
                (rs,n)->rs.getString(1),tenant,deliveryId,driver).stream().findFirst().orElse(null);
        }
        final String status=wanted;
        // The driver's app presses what actually happened, not the whole path: he can pick up and then hand over, and
        // the steps in between are detail the pool records when they are reported, never a gate on the handover.
        boolean allowed=switch(current){
            case "ASSIGNED" -> status.equals("PICKED_UP")||status.equals("DELIVERED")||status.equals("FAILED");
            case "PICKED_UP" -> status.equals("EN_ROUTE")||status.equals("ARRIVED")||status.equals("DELIVERED")||status.equals("FAILED");
            case "EN_ROUTE" -> status.equals("ARRIVED")||status.equals("DELIVERED")||status.equals("FAILED");
            case "ARRIVED" -> status.equals("DELIVERED")||status.equals("FAILED");
            default -> false;
        };
        if(!allowed) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Invalid delivery status transition");
        int changed=db.update("update delivery_assignments set status=?,updated_at=now() where tenant_id=? and id=? and driver_user_id=? and status=?",
            status,tenant,deliveryId,driver,current);
        if(changed==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.CONFLICT,"Delivery status changed concurrently");
        db.update("insert into delivery_events(id,tenant_id,delivery_id,status,by_user) values(?,?,?,?,?)",UUID.randomUUID(),tenant,deliveryId,status,driver);
        // The delivery is the last leg of the money: who moved it, from what, to what, and when.
        audit.record(driver,"DELIVERY_"+status,"DELIVERY",deliveryId.toString(),"{\"from\":\""+current+"\"}");
        UUID orderId=db.queryForObject("select order_id from delivery_assignments where tenant_id=? and id=?",UUID.class,tenant,deliveryId);
        // The answer is read before the row is handed back to the pool: after the reset the delivery is nobody's, and
        // asking for it as this driver answered 404 to the very press that reported the failure.
        TrackingView failedView = status.equals("FAILED") ? tracking(orderId, jwt) : null;
        if(status.equals("FAILED")){
            // A failed hand-over is not the end of the order: it goes back to the pool so another driver can take it, and
            // the failure stays in the delivery's own history. Before this the order stayed with the failed driver for
            // ever and nobody could hand it to anyone else.
            db.update("update delivery_assignments set status='AVAILABLE',driver_user_id=null,offered_until=null,updated_at=now() where tenant_id=? and id=?",
                    tenant,deliveryId);
        }
        if(status.equals("DELIVERED")){
            UUID driverEmployee=db.query("select id from company.employees where tenant_id=? and user_id=? and active=true",
                (rs,n)->rs.getObject(1,UUID.class),tenant,driver).stream().findFirst()
                .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.FORBIDDEN,"Driver employee profile required"));
            orders.transition(tenant,orderId,com.app.ordering.OrderAction.DELIVER,driverEmployee);
            accrueDeliveryFee(tenant,deliveryId,orderId,driver,driverEmployee);
        }
        return failedView != null ? failedView : tracking(orderId,jwt);
    }

    record AdminDeliveryView(UUID id,UUID orderId,String orderStatus,String vendorName,String employeeName,String driverName,
                             String status,OffsetDateTime estimatedAt,OffsetDateTime lastLocationAt,Integer etaMinutes,OffsetDateTime updatedAt){}

    /** The deliveries board: every delivery, whose driver has it, and when it should arrive. */
    @GetMapping("/deliveries")
    @PreAuthorize("hasAnyRole('COMPANY_ADMIN','SUPER_ADMIN','OFFICE_PROVIDER')")
    List<AdminDeliveryView> deliveries(@RequestParam(required=false) String status){
        String f=status==null||status.isBlank()?null:status.trim().toUpperCase();
        return db.query("""
            select d.id,d.order_id,o.status,coalesce(o.vendor_name,'-'),coalesce(e.full_name,'-'),coalesce(dr.full_name,'-'),
                   d.status,d.estimated_at,d.last_location_at,
                   case when d.estimated_at is null then null else greatest(0,ceil(extract(epoch from (d.estimated_at-now()))/60))::int end eta,
                   d.updated_at
              from delivery_assignments d
              join ordering.orders o on o.id=d.order_id and o.tenant_id=d.tenant_id
              left join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
              left join company.employees dr on dr.user_id=d.driver_user_id and dr.tenant_id=d.tenant_id
             where d.tenant_id=? and (?::text is null or d.status=?)
             order by d.updated_at desc limit 200
            """,(rs,n)->new AdminDeliveryView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),rs.getString(4),
                rs.getString(5),rs.getString(6),rs.getString(7),rs.getObject(8,OffsetDateTime.class),rs.getObject(9,OffsetDateTime.class),
                (Integer)rs.getObject(10),rs.getObject(11,OffsetDateTime.class)),TenantContext.require(),f,f);
    }

    /**
     * The delivery fee of a delivery our own driver made is his money, recorded once per delivery.
     * The restaurant that did not deliver loses that fee from its settlement, so the same pound is never paid twice.
     */
    private void accrueDeliveryFee(UUID tenant,UUID deliveryId,UUID orderId,UUID driverUser,UUID driverEmployee){
        BigDecimal fee=db.query("select delivery_fee from ordering.orders where tenant_id=? and id=?",
            (rs,n)->rs.getBigDecimal(1),tenant,orderId).stream().findFirst().orElse(null);
        if(fee==null||fee.signum()<=0) return;
        db.update("insert into public.driver_earnings(id,tenant_id,delivery_id,order_id,driver_user_id,driver_employee_id,amount) "
            + "values(?,?,?,?,?,?,?) on conflict (tenant_id,delivery_id) do nothing",
            UUID.randomUUID(),tenant,deliveryId,orderId,driverUser,driverEmployee,fee);
    }

    @GetMapping("/driver/deliveries")
    @PreAuthorize("hasRole('DRIVER')")
    List<DriverDeliveryView> myDeliveries(@AuthenticationPrincipal Jwt jwt){
        return db.query("""
            select d.id,d.order_id,d.status,d.estimated_at,d.updated_at,o.vendor_name,e.full_name,o.delivery_label
              from delivery_assignments d
              join ordering.orders o on o.id=d.order_id and o.tenant_id=d.tenant_id
              left join company.employees e on e.id=o.employee_id and e.tenant_id=o.tenant_id
             where d.tenant_id=? and d.driver_user_id=?
             order by d.updated_at desc
            """,(rs,n)->new DriverDeliveryView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),rs.getString(3),
                rs.getObject(4,OffsetDateTime.class),rs.getObject(5,OffsetDateTime.class),rs.getString(6),rs.getString(7),rs.getString(8)),
            TenantContext.require(),UUID.fromString(jwt.getSubject()));
    }

    @GetMapping("/orders/{orderId}/tracking")
    TrackingView tracking(@PathVariable UUID orderId,@AuthenticationPrincipal Jwt jwt){
        UUID tenant=TenantContext.require();
        OrderView order=orders.findOrder(tenant,orderId).orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        List<String> roles=jwt.getClaimAsStringList("roles");
        boolean staff=roles!=null&&roles.stream().anyMatch(r->List.of("COMPANY_ADMIN","VENDOR_MANAGER","SUPER_ADMIN").contains(r));
        UUID user=UUID.fromString(jwt.getSubject());
        if(roles!=null&&roles.contains("DRIVER")){
            Integer assigned=db.queryForObject("select count(*) from delivery_assignments where tenant_id=? and order_id=? and driver_user_id=?",Integer.class,tenant,orderId,user);
            if(assigned==null||assigned==0) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        }else if(!staff){
            UUID employee=company.findEmployeeByUser(tenant,user)
                .orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND)).id();
            if(!order.employeeId().equals(employee)) throw new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        double[] dest=db.query("select latitude,longitude from delivery_destinations where tenant_id=?",(rs,n)->new double[]{rs.getDouble(1),rs.getDouble(2)},tenant).stream().findFirst().orElse(null);
        TrackingView base=db.query("select id,order_id,status,estimated_at,latitude,longitude,accuracy_meters,last_location_at,route_eta_minutes,route_distance_m,extract(epoch from (now()-route_at))/60 from delivery_assignments where tenant_id=? and order_id=?",
            (rs,n)->{
                BigDecimal lat=rs.getBigDecimal(5),lon=rs.getBigDecimal(6);
                String status=rs.getString(3);
                boolean active=!status.equals("DELIVERED")&&!status.equals("FAILED");
                EtaCalculator.Eta eta=null;
                String source=null;
                if(dest!=null&&lat!=null&&lon!=null&&active) {
                    Integer roadMinutes=(Integer)rs.getObject(9);
                    double ageMinutes=rs.getObject(11)==null?-1:rs.getDouble(11);
                    if(roadMinutes!=null&&ageMinutes>=0&&ageMinutes<5) {   // a recent answer from the routing provider, counted down by the time since
                        eta=new EtaCalculator.Eta(rs.getInt(10),(int)Math.max(1,roadMinutes-Math.floor(ageMinutes)));
                        source="ROUTE";
                    } else {
                        eta=EtaCalculator.estimate(lat.doubleValue(),lon.doubleValue(),dest[0],dest[1],speedKmh);
                        source="ESTIMATE";
                    }
                }
                return new TrackingView(rs.getObject(1,UUID.class),rs.getObject(2,UUID.class),status,
                    rs.getObject(4,OffsetDateTime.class),lat,lon,
                    rs.getObject(7)==null?null:rs.getDouble(7),rs.getObject(8,OffsetDateTime.class),eta==null?null:eta.minutes(),eta==null?null:eta.distanceMeters(),source);
            },tenant,orderId)
            .stream().findFirst().orElseThrow(()->new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND,"Delivery not assigned yet"));
        return enrich(base,tenant);
    }

    /** Adds who is driving, what happened and when, the route driven so far (last 300 points) and where it is going. */
    private TrackingView enrich(TrackingView b,UUID tenant){
        List<EventView> events=db.query("select status,at from delivery_events where tenant_id=? and delivery_id=? order by at",
            (rs,n)->new EventView(rs.getString(1),rs.getObject(2,OffsetDateTime.class)),tenant,b.id());
        List<PointView> path=db.query("select latitude,longitude,recorded_at from (select * from delivery_location_history where tenant_id=? and delivery_id=? order by recorded_at desc limit 300) t order by recorded_at",
            (rs,n)->new PointView(rs.getBigDecimal(1),rs.getBigDecimal(2),rs.getObject(3,OffsetDateTime.class)),tenant,b.id());
        String driver=db.query("select e.full_name from delivery_assignments a join company.employees e on e.user_id=a.driver_user_id where a.tenant_id=? and a.id=?",
            (rs,n)->rs.getString(1),tenant,b.id()).stream().findFirst().orElse(null);
        DestinationView destination=db.query("select latitude,longitude,label from delivery_destinations where tenant_id=?",
            (rs,n)->new DestinationView(rs.getBigDecimal(1),rs.getBigDecimal(2),rs.getString(3)),tenant).stream().findFirst().orElse(null);
        return new TrackingView(b.id(),b.orderId(),b.status(),b.estimatedAt(),b.latitude(),b.longitude(),b.accuracyMeters(),b.lastLocationAt(),
            b.etaMinutes(),b.distanceMeters(),b.etaSource(),driver,events,path,destination);
    }
}
