package kg.tulpar.geo.infrastructure.external;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.geo.domain.GeocodingPort;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

@Component
public class GeocodingProxyAdapter implements GeocodingPort {

    private static final int ENTRY_POINT_MATCH_RADIUS_METERS = 250;

    private final EntryPointQueryPort entryPointPort;
    private final List<GeocodingProvider> providers;

    private final Cache<String, List<PlaceSuggestion>> searchCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10))
            .maximumSize(5_000)
            .build();

    private final Cache<String, String> reverseCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10))
            .maximumSize(5_000)
            .build();

    public GeocodingProxyAdapter(EntryPointQueryPort entryPointPort, List<GeocodingProvider> providers) {
        this.entryPointPort = entryPointPort;
        this.providers = providers.stream()
                .sorted(Comparator.comparingInt(GeocodingProvider::order))
                .toList();
    }

    @Override
    public List<PlaceSuggestion> search(String query, GeoPoint bias, int limit, String lang) {
        String normLang = normalizeLang(lang);
        String cacheKey = query.trim().toLowerCase(Locale.ROOT) + "|" + normLang + "|" + limit
                + (bias != null ? "|" + roundCoord(bias.lat()) + "," + roundCoord(bias.lng()) : "");

        List<PlaceSuggestion> cached = searchCache.getIfPresent(cacheKey);
        if (cached != null) {
            return cached;
        }

        // Only cache non-empty upstream results so transient throttling does not pin local fallback for 10m.
        for (GeocodingProvider provider : providers) {
            List<GeocodingProvider.RawPlaceCandidate> candidates = provider.search(query, bias, limit, normLang);
            if (!candidates.isEmpty()) {
                List<PlaceSuggestion> enriched = candidates.stream()
                        .map(c -> provider.enrich(c, matchNearbyEntryPoints(c.point(), normLang)))
                        .toList();
                searchCache.put(cacheKey, enriched);
                return enriched;
            }
        }
        return localFallbackSuggestions(query, limit, normLang);
    }

    @Override
    public ReverseGeocodeResult reverse(GeoPoint point, String lang) {
        String normLang = normalizeLang(lang);
        String cacheKey = roundCoord(point.lat()) + "," + roundCoord(point.lng()) + "|" + normLang;
        String formatted = reverseCache.getIfPresent(cacheKey);
        if (formatted == null) {
            for (GeocodingProvider provider : providers) {
                Optional<String> upstream = provider.reverse(point, normLang);
                if (upstream.isPresent()) {
                    formatted = upstream.get();
                    reverseCache.put(cacheKey, formatted);
                    break;
                }
            }
        }
        if (formatted == null || formatted.isBlank()) {
            formatted = formatCoordinateAddress(point);
        }

        List<EntryPointQueryPort.NearbyEntryPoint> nearby =
                entryPointPort.findNearby(point, ENTRY_POINT_MATCH_RADIUS_METERS, normLang);
        NearestEntryPoint nearest = nearby.isEmpty() ? null : new NearestEntryPoint(
                nearby.getFirst().id(),
                nearby.getFirst().name(),
                nearby.getFirst().barrierCode(),
                nearby.getFirst().distanceMeters(),
                nearby.getFirst().lat(),
                nearby.getFirst().lng()
        );
        return new ReverseGeocodeResult(formatted, point.lat(), point.lng(), nearest);
    }

    private List<PlaceSuggestion> localFallbackSuggestions(String query, int limit, String lang) {
        return entryPointPort.findMatchingByQuery(query, limit).stream()
                .map(ep -> new PlaceSuggestion(
                        "ep_" + ep.id(),
                        ep.localizedName(lang),
                        ep.address(),
                        ep.lat(),
                        ep.lng(),
                        List.of(new MatchedEntryPoint(
                                ep.id(), ep.localizedName(lang), ep.barrierCode(), ep.lat(), ep.lng()
                        ))
                ))
                .toList();
    }

    private List<MatchedEntryPoint> matchNearbyEntryPoints(GeoPoint point, String lang) {
        return entryPointPort.findNearby(point, ENTRY_POINT_MATCH_RADIUS_METERS, lang).stream()
                .limit(3)
                .map(ep -> new MatchedEntryPoint(ep.id(), ep.name(), ep.barrierCode(), ep.lat(), ep.lng()))
                .toList();
    }

    private String normalizeLang(String lang) {
        return "ky".equalsIgnoreCase(lang) ? "ky" : "en";
    }

    private String roundCoord(double val) {
        return String.format(Locale.US, "%.4f", val);
    }

    private String formatCoordinateAddress(GeoPoint p) {
        return String.format(Locale.US, "Bishkek (%.5f, %.5f)", p.lat(), p.lng());
    }
}
