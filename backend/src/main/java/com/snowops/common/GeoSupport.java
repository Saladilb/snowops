package com.snowops.common;

import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.PrecisionModel;

import java.util.List;

public final class GeoSupport {
    private static final GeometryFactory GEOMETRY_FACTORY = new GeometryFactory(new PrecisionModel(), 4326);
    private static final double EARTH_RADIUS_METERS = 6_371_000;

    private GeoSupport() {
    }

    public static LineString lineString(List<LatLon> coordinates) {
        if (coordinates == null || coordinates.size() < 2) {
            throw DomainException.badRequest("ROAD_GEOMETRY_TOO_SHORT", "Дорожный сегмент должен содержать минимум две координаты.");
        }
        Coordinate[] points = coordinates.stream()
            .map(value -> new Coordinate(value.lon(), value.lat()))
            .toArray(Coordinate[]::new);
        return GEOMETRY_FACTORY.createLineString(points);
    }

    public static Point point(double lat, double lon) {
        Point point = GEOMETRY_FACTORY.createPoint(new Coordinate(lon, lat));
        point.setSRID(4326);
        return point;
    }

    public static double haversineMeters(Point first, Point second) {
        double lat1 = Math.toRadians(first.getY());
        double lat2 = Math.toRadians(second.getY());
        double deltaLat = lat2 - lat1;
        double deltaLon = Math.toRadians(second.getX() - first.getX());
        double a = Math.sin(deltaLat / 2) * Math.sin(deltaLat / 2)
            + Math.cos(lat1) * Math.cos(lat2) * Math.sin(deltaLon / 2) * Math.sin(deltaLon / 2);
        return EARTH_RADIUS_METERS * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    public static double lengthMeters(LineString lineString) {
        double result = 0;
        for (int index = 1; index < lineString.getNumPoints(); index++) {
            result += haversineMeters(lineString.getPointN(index - 1), lineString.getPointN(index));
        }
        return result;
    }

    public record LatLon(double lat, double lon) {
    }
}
