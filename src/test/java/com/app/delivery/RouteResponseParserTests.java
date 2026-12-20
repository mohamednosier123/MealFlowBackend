package com.app.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class RouteResponseParserTests {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void readsAnOsrmAnswerInMinutesAndMetres() {
        var eta = RouteResponseParser.osrm(mapper, "{\"code\":\"Ok\",\"routes\":[{\"duration\":612.3,\"distance\":4210.5}]}");
        assertThat(eta).isPresent();
        assertThat(eta.get().minutes()).isEqualTo(11);
        assertThat(eta.get().distanceMeters()).isEqualTo(4211);
    }

    @Test
    void readsAnOpenRouteServiceAnswer() {
        var eta = RouteResponseParser.openRouteService(mapper, "{\"routes\":[{\"summary\":{\"distance\":1000.0,\"duration\":30.0}}]}");
        assertThat(eta).isPresent();
        assertThat(eta.get().minutes()).isEqualTo(1);       // never less than one minute
    }

    @Test
    void anythingElseMeansUseTheEstimateInstead() {
        assertThat(RouteResponseParser.osrm(mapper, "{\"code\":\"NoRoute\"}")).isEmpty();
        assertThat(RouteResponseParser.osrm(mapper, "not json")).isEmpty();
        assertThat(RouteResponseParser.osrm(mapper, "{\"code\":\"Ok\",\"routes\":[]}")).isEmpty();
        assertThat(RouteResponseParser.openRouteService(mapper, "{}")).isEmpty();
    }
}
