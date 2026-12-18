package kg.tulpar.geo.domain;

import kg.tulpar.common.domain.GeoPoint;

import java.util.List;
import java.util.UUID;

public interface GeocodingPort {

    record MatchedEntryPoint(
            UUID id,
            String name,
            String barrierCode,
            double lat,
            double lng
    ) {
    }

    record PlaceSuggestion(
            String placeId,
            String title,
            String subtitle,
            double lat,
            double lng,
            List<MatchedEntryPoint> matchedEntryPoints
    ) {
    }

    record NearestEntryPoint(
            UUID id,
            String name,
            String barrierCode,
            int distanceMeters,
            double lat,
            double lng
    ) {
    }

    record ReverseGeocodeResult(
            String formattedAddress,
            double lat,
            double lng,
            NearestEntryPoint nearestEntryPoint
    ) {
    }

    List<PlaceSuggestion> search(String query, GeoPoint bias, int limit, String lang);

    ReverseGeocodeResult reverse(GeoPoint point, String lang);
}
