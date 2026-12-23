package kg.tulpar.geo.infrastructure.external;

import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.geo.domain.GeocodingPort;

import java.util.List;
import java.util.Optional;

/**
 * Strategy interface for ordered upstream geocoding providers.
 */
public interface GeocodingProvider {

    int order();

    record RawPlaceCandidate(
            String placeId,
            String title,
            String subtitle,
            GeoPoint point
    ) {
    }

    List<RawPlaceCandidate> search(String query, GeoPoint bias, int limit, String lang);

    Optional<String> reverse(GeoPoint point, String lang);

    default GeocodingPort.PlaceSuggestion enrich(
            RawPlaceCandidate raw,
            List<GeocodingPort.MatchedEntryPoint> nearbyEntryPoints
    ) {
        return new GeocodingPort.PlaceSuggestion(
                raw.placeId(),
                raw.title(),
                raw.subtitle(),
                raw.point().lat(),
                raw.point().lng(),
                nearbyEntryPoints
        );
    }
}
