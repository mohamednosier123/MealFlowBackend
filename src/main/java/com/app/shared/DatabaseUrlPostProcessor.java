package com.app.shared;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Lets DB_URL be a plain postgres:// connection string.
 *
 * Managed hosts hand out something like postgres://user:pass@host:5432/db, and this app speaks jdbc:. Rather than make a person
 * retype the host, port and password into three variables, a postgres:// URL is split into the jdbc url plus credentials here.
 * A URL that already starts with jdbc: is left alone, so nothing changes for the local setup.
 */
public class DatabaseUrlPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String url = environment.getProperty("DB_URL");
        if (url == null || url.isBlank() || url.startsWith("jdbc:")) return;
        if (!url.startsWith("postgres://") && !url.startsWith("postgresql://")) return;

        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            int port = uri.getPort() < 0 ? 5432 : uri.getPort();
            String database = uri.getPath() == null ? "" : uri.getPath().replaceFirst("^/", "");
            if (host == null || database.isEmpty()) return;

            // Keep the query string: managed hosts such as Neon require ?sslmode=require, and dropping it turns a working
            // connection string into one that cannot connect at all.
            String query = uri.getRawQuery();
            String jdbcUrl = "jdbc:postgresql://" + host + ":" + port + "/" + database
                    + (query == null || query.isBlank() ? "" : "?" + query);

            Map<String, Object> properties = new LinkedHashMap<>();
            properties.put("spring.datasource.url", jdbcUrl);

            String userInfo = uri.getUserInfo();
            if (userInfo != null && userInfo.contains(":")) {
                String[] parts = userInfo.split(":", 2);
                properties.put("spring.datasource.username", URLDecoder.decode(parts[0], StandardCharsets.UTF_8));
                properties.put("spring.datasource.password", URLDecoder.decode(parts[1], StandardCharsets.UTF_8));
            }
            environment.getPropertySources().addFirst(new MapPropertySource("databaseUrlFromPostgresUri", properties));
        } catch (RuntimeException ignored) {
            // A malformed URL is left for the normal configuration to report.
        }
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
