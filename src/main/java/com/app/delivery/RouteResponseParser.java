package com.app.delivery;

import java.util.Optional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reads the two common answer shapes. Kept apart from the HTTP code so it can be tested with plain strings. */
final class RouteResponseParser {
    private RouteResponseParser() {}

    /** OSRM: {"code":"Ok","routes":[{"duration":612.3,"distance":4210.5}]} (seconds, metres). */
    static Optional<EtaCalculator.Eta> osrm(ObjectMapper mapper, String body) {
        try {
            JsonNode json = mapper.readTree(body);
            if (!"Ok".equals(json.path("code").asString(""))) return Optional.empty();
            return fromRoute(json.path("routes").path(0));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** OpenRouteService: {"routes":[{"summary":{"distance":4210.5,"duration":612.3}}]}. */
    static Optional<EtaCalculator.Eta> openRouteService(ObjectMapper mapper, String body) {
        try {
            return fromRoute(mapper.readTree(body).path("routes").path(0).path("summary"));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static Optional<EtaCalculator.Eta> fromRoute(JsonNode route) {
        if (route.isMissingNode() || !route.has("duration") || !route.has("distance")) return Optional.empty();
        double seconds = route.path("duration").asDouble(-1), meters = route.path("distance").asDouble(-1);
        if (seconds < 0 || meters < 0) return Optional.empty();
        return Optional.of(new EtaCalculator.Eta((int) Math.round(meters), (int) Math.max(1, Math.ceil(seconds / 60.0))));
    }
}
