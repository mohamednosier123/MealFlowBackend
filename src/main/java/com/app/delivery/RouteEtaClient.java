package com.app.delivery;

import java.util.Optional;

/**
 * Asks a routing provider how long the drive takes. Free providers answer with the road network but without live traffic; a paid
 * provider (Google Routes, Mapbox driving-traffic, HERE) plugs in by implementing this interface and being selected with app.routing.provider.
 * An answer of Optional.empty() (no key, timeout, bad reply) means "use the straight-line estimate", never an error for the driver.
 */
interface RouteEtaClient {
    Optional<EtaCalculator.Eta> route(double fromLat, double fromLon, double toLat, double toLon);
}
