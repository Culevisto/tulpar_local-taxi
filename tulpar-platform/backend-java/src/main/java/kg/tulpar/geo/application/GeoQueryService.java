package kg.tulpar.geo.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.geo.domain.GeocodingPort;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class GeoQueryService {

    private static final int DEFAULT_RADIUS_METERS = 500;
    private static final int MAX_RADIUS_METERS = 2000;

    private final GeocodingPort geocodingPort;
    private final EntryPointQueryPort entryPointPort;

    public GeoQueryService(GeocodingPort geocodingPort, EntryPointQueryPort entryPointPort) {
        this.geocodingPort = geocodingPort;
        this.entryPointPort = entryPointPort;
    }

    public List<GeocodingPort.PlaceSuggestion> search(
            String query, Double lat, Double lng, Integer limit, String lang
    ) {
        if (query == null || query.trim().length() < 2) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Search query 'q' must be at least 2 characters.",
                    List.of(new FieldValidationError("q", "MIN_LENGTH", "At least 2 characters required"))
            );
        }
        int normalizedLimit = (limit == null) ? 6 : Math.max(1, Math.min(limit, 20));
        GeoPoint bias = (lat != null && lng != null) ? new GeoPoint(lat, lng).requireWithinBishkek() : null;
        return geocodingPort.search(query, bias, normalizedLimit, lang);
    }

    public GeocodingPort.ReverseGeocodeResult reverse(double lat, double lng, String lang) {
        GeoPoint point = new GeoPoint(lat, lng).requireWithinBishkek();
        return geocodingPort.reverse(point, lang);
    }

    public List<EntryPointQueryPort.NearbyEntryPoint> nearbyEntryPoints(
            double lat, double lng, Integer radiusMeters, String lang
    ) {
        GeoPoint point = new GeoPoint(lat, lng).requireWithinBishkek();
        int radius = radiusMeters == null ? DEFAULT_RADIUS_METERS : radiusMeters;
        if (radius < 1 || radius > MAX_RADIUS_METERS) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "radiusMeters must be between 1 and " + MAX_RADIUS_METERS + ".",
                    List.of(new FieldValidationError("radiusMeters", "OUT_OF_RANGE", "Must be in 1..2000"))
            );
        }
        return entryPointPort.findNearby(point, radius, lang);
    }
}
