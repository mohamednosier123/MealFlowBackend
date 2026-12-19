package com.app.delivery;

/**
 * A simple, honest estimate of how long a driver still needs: straight-line distance, stretched by a road factor, at an average city speed.
 * It is not a routing engine (no traffic, no one-way streets); a maps provider can replace it behind the same call.
 */
final class EtaCalculator {

    private static final double EARTH_RADIUS_METERS = 6_371_000;
    /** Roads are longer than the straight line between two points. */
    private static final double ROAD_FACTOR = 1.3;

    record Eta(int distanceMeters, int minutes) {}

    private EtaCalculator() {}

    static double straightLineMeters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** Distance along the road (estimated) and minutes at {@code speedKmh}; at least one minute. */
    static Eta estimate(double driverLat, double driverLon, double destLat, double destLon, double speedKmh) {
        double speed = speedKmh > 1 ? speedKmh : 25;
        double meters = straightLineMeters(driverLat, driverLon, destLat, destLon) * ROAD_FACTOR;
        int minutes = (int) Math.max(1, Math.ceil(meters / 1000.0 / speed * 60.0));
        return new Eta((int) Math.round(meters), minutes);
    }
}
