package com.app.demo;

import static org.assertj.core.api.Assertions.assertThat;

import com.app.TestcontainersConfig;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** The demo data a developer gets with the dev profile: an account for every role and something to try in every part of the app. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "app.routing.provider=none")
@ActiveProfiles("dev")
@Import(TestcontainersConfig.class)
class DemoDataTests {

    @Value("${local.server.port}") int port;
    @Autowired JdbcTemplate db;
    private final HttpClient http = HttpClient.newHttpClient();

    private int loginStatus(String email) throws Exception {
        HttpRequest r = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/auth/login")).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"" + email + "\",\"password\":\"ChangeMe-123!\"}")).build();
        return http.send(r, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    void everyRoleHasADemoAccountThatCanSignIn() throws Exception {
        for (String email : List.of("admin@demo.local", "employee@demo.local", "employee2@demo.local", "vendor@demo.local", "driver@demo.local", "buffet@demo.local", "finance@demo.local", "office@demo.local")) {
            assertThat(loginStatus(email)).as(email).isEqualTo(200);
        }
    }

    @Test
    void thereIsSomethingToTryInEachFeature() {
        // a READY order waiting for a driver, and one waiting for the restaurant
        assertThat(db.queryForObject("select count(*) from ordering.orders where status='READY' and note like 'Demo: ready%'", Integer.class)).isGreaterThanOrEqualTo(1);
        assertThat(db.queryForObject("select count(*) from ordering.orders where status='SUBMITTED' and note like 'Demo: waiting%'", Integer.class)).isGreaterThanOrEqualTo(1);
        // Office Services are on, with products and the office boy registered
        assertThat(db.queryForObject("select count(*) from office.settings where enabled", Integer.class)).isGreaterThanOrEqualTo(1);
        assertThat(db.queryForObject("select count(*) from office.products", Integer.class)).isGreaterThanOrEqualTo(7);
        assertThat(db.queryForObject("select count(*) from office.providers where active", Integer.class)).isGreaterThanOrEqualTo(1);
        // an open buffet and stock that is already below its alert level
        assertThat(db.queryForObject("select count(*) from buffet_sessions", Integer.class)).isGreaterThanOrEqualTo(1);
        assertThat(db.queryForObject("select count(*) from buffet_items", Integer.class)).isGreaterThanOrEqualTo(3);
        assertThat(db.queryForObject("select count(*) from inventory.stock_items", Integer.class)).isGreaterThanOrEqualTo(2);
    }
}
