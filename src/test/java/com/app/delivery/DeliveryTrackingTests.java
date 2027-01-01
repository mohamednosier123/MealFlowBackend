package com.app.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.TestcontainersConfig;
import com.app.company.AddEmployeeCommand;
import com.app.company.CompanyApi;
import com.app.company.CompanyView;
import com.app.company.EmployeeView;
import com.app.company.RegisterCompanyCommand;
import com.app.identity.Role;
import com.app.ordering.OrderAction;
import com.app.ordering.OrderLineInput;
import com.app.ordering.OrderView;
import com.app.ordering.OrderingApi;
import com.app.ordering.PlaceOrderCommand;
import com.app.shared.Money;
import com.app.vendor.MenuItemView;
import com.app.vendor.VendorApi;
import com.app.vendor.VendorType;
import com.app.vendor.VendorView;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** A delivery from assignment to hand-over, over HTTP: the employee sees who drives, every step with its time, the route and the destination. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"app.security.jwt.secret=test-secret-test-secret-test-secret-0123", "app.routing.provider=none"})
@Import(TestcontainersConfig.class)
class DeliveryTrackingTests {

    private static final String PASSWORD = "password-12345";
    private static final Pattern TOKEN = Pattern.compile("\"token\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*\"([^\"]+)\"");

    @Value("${local.server.port}") int port;
    @Autowired CompanyApi companyApi;
    @Autowired VendorApi vendorApi;
    @Autowired OrderingApi ordering;
    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> call(String method, String path, String token, String json) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json");
        if (token != null) b.header("Authorization", "Bearer " + token);
        b.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String login(String email) throws Exception {
        HttpResponse<String> r = call("POST", "/api/v1/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}");
        Matcher m = TOKEN.matcher(r.body());
        assertThat(m.find()).as("login " + email + ": " + r.body()).isTrue();
        return m.group(1);
    }

    @Test
    void theEmployeeSeesTheDriverEveryStepWithItsTimeTheRouteAndTheDestination() throws Exception {
        String s = UUID.randomUUID().toString().substring(0, 8);
        CompanyView company = companyApi.registerCompany(new RegisterCompanyCommand("Co " + s, "Admin", "admin@" + s + ".test", PASSWORD));
        UUID t = company.id();
        EmployeeView eve = companyApi.addEmployee(t, new AddEmployeeCommand("Eve", "eve@" + s + ".test", PASSWORD, null));
        EmployeeView manager = companyApi.addEmployee(t, new AddEmployeeCommand("Vera", "vera@" + s + ".test", PASSWORD, null, Set.of(Role.VENDOR_MANAGER)));
        EmployeeView driver = companyApi.addEmployee(t, new AddEmployeeCommand("Dan Driver", "dan@" + s + ".test", PASSWORD, null, Set.of(Role.DRIVER)));
        VendorView vendor = vendorApi.createVendor(t, "Cafe " + s, VendorType.RESTAURANT, null, Money.egp("20"));
        UUID cat = vendorApi.addCategory(t, vendor.id(), "Breakfast").id();
        MenuItemView foul = vendorApi.addItem(t, vendor.id(), cat, "Foul", null, Money.egp("40"));
        OrderView order = ordering.placeOrder(t, eve.id(), new PlaceOrderCommand(vendor.id(), List.of(new OrderLineInput(foul.id(), 1)), null), null);
        for (OrderAction a : List.of(OrderAction.ACCEPT, OrderAction.PREPARE, OrderAction.MARK_READY)) ordering.transition(t, order.id(), a, manager.id());

        String admin = login("admin@" + s + ".test"), eveToken = login("eve@" + s + ".test"), dan = login("dan@" + s + ".test");

        // before anyone is assigned the employee gets a clear "not assigned yet", not a server error
        assertThat(call("GET", "/api/v1/orders/" + order.id() + "/tracking", eveToken, null).statusCode()).isEqualTo(404);

        assertThat(call("PUT", "/api/v1/company/delivery-destination", admin, "{\"latitude\":30.0600,\"longitude\":31.2200,\"label\":\"Office\"}").statusCode()).isEqualTo(200);
        HttpResponse<String> assigned = call("POST", "/api/v1/orders/" + order.id() + "/delivery/assign", admin, "{\"driverUserId\":\"" + driver.userId() + "\"}");
        assertThat(assigned.statusCode()).as(assigned.body()).isEqualTo(200);
        Matcher id = ID.matcher(assigned.body());
        assertThat(id.find()).isTrue();
        String delivery = id.group(1);

        // the driver cannot open the order, so his own list has to say what to collect and for whom
        HttpResponse<String> mine = call("GET", "/api/v1/driver/deliveries", dan, null);
        assertThat(mine.statusCode()).as(mine.body()).isEqualTo(200);
        assertThat(mine.body()).contains("\"vendorName\":\"Cafe " + s + "\"").contains("\"employeeName\":\"Eve\"");

        assertThat(call("POST", "/api/v1/driver/deliveries/" + delivery + "/status", dan, "{\"status\":\"PICKED_UP\"}").statusCode()).isEqualTo(200);
        assertThat(call("POST", "/api/v1/driver/deliveries/" + delivery + "/status", dan, "{\"status\":\"EN_ROUTE\"}").statusCode()).isEqualTo(200);
        assertThat(call("POST", "/api/v1/driver/deliveries/" + delivery + "/location", dan, "{\"latitude\":30.0500,\"longitude\":31.2300,\"accuracyMeters\":8}").statusCode()).isIn(200, 204);
        assertThat(call("POST", "/api/v1/driver/deliveries/" + delivery + "/status", dan, "{\"status\":\"ARRIVED\"}").statusCode()).isEqualTo(200);
        assertThat(call("POST", "/api/v1/driver/deliveries/" + delivery + "/status", dan, "{\"status\":\"DELIVERED\"}").statusCode()).isEqualTo(200);

        HttpResponse<String> tracking = call("GET", "/api/v1/orders/" + order.id() + "/tracking", eveToken, null);
        assertThat(tracking.statusCode()).as(tracking.body()).isEqualTo(200);
        String body = tracking.body();
        assertThat(body).contains("\"driverName\":\"Dan Driver\"").contains("\"status\":\"DELIVERED\"").contains("\"label\":\"Office\"");
        // every step is in the timeline, in order
        int assignedAt = body.indexOf("\"status\":\"ASSIGNED\""), pickedAt = body.indexOf("\"status\":\"PICKED_UP\""), enRouteAt = body.indexOf("\"status\":\"EN_ROUTE\"");
        int arrivedAt = body.indexOf("\"status\":\"ARRIVED\""), deliveredAt = body.indexOf("\"status\":\"DELIVERED\"", arrivedAt);
        assertThat(assignedAt).isPositive();
        assertThat(List.of(assignedAt, pickedAt, enRouteAt, arrivedAt, deliveredAt)).isSorted();
        assertThat(body).contains("\"path\":[{\"latitude\":30.0500000");   // the driven route
    }
}
