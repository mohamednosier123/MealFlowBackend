package com.app.delivery;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Picks the routing provider from configuration (app.routing.provider): "osrm" (free, no key, the public demo server is for light use),
 * "ors" (OpenRouteService, free key in ROUTING_API_KEY) or "none". Short timeouts: the driver's phone must never wait for a map.
 */
@Component
class RoutingClients implements RouteEtaClient {

    private final String provider;
    private final String osrmUrl;
    private final String apiKey;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    RoutingClients(@Value("${app.routing.provider:osrm}") String provider, @Value("${app.routing.osrm-url:https://router.project-osrm.org}") String osrmUrl,
                   @Value("${app.routing.api-key:}") String apiKey, ObjectMapper mapper) {
        this.provider = provider.toLowerCase(Locale.ROOT);
        this.osrmUrl = osrmUrl.endsWith("/") ? osrmUrl.substring(0, osrmUrl.length() - 1) : osrmUrl;
        this.apiKey = apiKey;
        this.mapper = mapper;
    }

    @Override
    public Optional<EtaCalculator.Eta> route(double fromLat, double fromLon, double toLat, double toLon) {
        try {
            switch (provider) {
                case "osrm": {
                    String url = String.format(Locale.ROOT, "%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=false", osrmUrl, fromLon, fromLat, toLon, toLat);
                    return send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3)).GET().build()).flatMap(b -> RouteResponseParser.osrm(mapper, b));
                }
                case "ors": {
                    if (apiKey.isBlank()) return Optional.empty();
                    String body = String.format(Locale.ROOT, "{\"coordinates\":[[%.6f,%.6f],[%.6f,%.6f]]}", fromLon, fromLat, toLon, toLat);
                    HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.openrouteservice.org/v2/directions/driving-car")).timeout(Duration.ofSeconds(3))
                            .header("Authorization", apiKey).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
                    return send(req).flatMap(b -> RouteResponseParser.openRouteService(mapper, b));
                }
                default:
                    return Optional.empty();
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private Optional<String> send(HttpRequest request) throws Exception {
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        return response.statusCode() == 200 ? Optional.of(response.body()) : Optional.empty();
    }
}
