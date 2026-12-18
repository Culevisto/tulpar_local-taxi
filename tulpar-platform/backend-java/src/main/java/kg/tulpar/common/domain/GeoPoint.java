package kg.tulpar.common.domain;

import java.util.List;

/**
 * WGS84 coordinate pair with Bishkek service area bounding-box guard.
 */
public record GeoPoint(double lat, double lng) {

    public static final double BISHKEK_MIN_LAT = 42.75;
    public static final double BISHKEK_MAX_LAT = 42.98;
    public static final double BISHKEK_MIN_LNG = 74.40;
    public static final double BISHKEK_MAX_LNG = 74.75;

    public GeoPoint {
        if (!Double.isFinite(lat) || lat < -90.0 || lat > 90.0) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Latitude must be between -90 and 90.",
                    List.of(new FieldValidationError("lat", "INVALID_COORDINATE", "Latitude out of range"))
            );
        }
        if (!Double.isFinite(lng) || lng < -180.0 || lng > 180.0) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Longitude must be between -180 and 180.",
                    List.of(new FieldValidationError("lng", "INVALID_COORDINATE", "Longitude out of range"))
            );
        }
    }

    public boolean isWithinBishkek() {
        return lat >= BISHKEK_MIN_LAT && lat <= BISHKEK_MAX_LAT
                && lng >= BISHKEK_MIN_LNG && lng <= BISHKEK_MAX_LNG;
    }

    public GeoPoint requireWithinBishkek() {
        if (!isWithinBishkek()) {
            throw new TulparException(
                    ErrorCode.OUTSIDE_SERVICE_AREA,
                    "Coordinates (" + lat + ", " + lng + ") are outside the Bishkek service area."
            );
        }
        return this;
    }
}
