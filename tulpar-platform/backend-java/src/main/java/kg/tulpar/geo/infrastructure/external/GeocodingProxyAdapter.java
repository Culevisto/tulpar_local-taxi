package kg.tulpar.geo.infrastructure.external;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.geo.domain.GeocodingPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class GeocodingProxyAdapter implements GeocodingPort {

    private static final Logger log = LoggerFactory.getLogger(GeocodingProxyAdapter.class);
    private static final String BISHKEK_DEFAULT_VIEWBOX = "74.40,42.98,74.75,42.75";

    private final EntryPointQueryPort entryPointPort;
    private final TulparProperties properties;
    private final RestClient restClient;
    private final Bucket nominatimLimiter = Bucket.builder()
            .addLimit(Bandwidth.builder().capacity(1).refillGreedy(1, Duration.ofSeconds(1)).build())
            .build();

    private final Cache<String, List<PlaceSuggestion>> searchCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10))
            .maximumSize(5_000)
            .build();

    private final Cache<String, String> reverseCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(10))
            .maximumSize(5_000)
            .build();

    public GeocodingProxyAdapter(EntryPointQueryPort entryPointPort, TulparProperties properties) {
        this.entryPointPort = entryPointPort;
        this.properties = properties;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public List<PlaceSuggestion> search(String query, GeoPoint bias, int limit, String lang) {
        String normLang = normalizeLang(lang);
        String cacheKey = query.trim().toLowerCase(Locale.ROOT) + "|" + normLang + "|" + limit
                + (bias != null ? "|" + roundCoord(bias.lat()) + "," + roundCoord(bias.lng()) : "");

        List<PlaceSuggestion> cached = searchCache.get(cacheKey, k -> fetchSuggestions(query, bias, limit, normLang));
        if (cached != null && !cached.isEmpty()) {
            return cached;
        }
        return localFallbackSuggestions(query, limit, normLang);
    }

    @Override
    public ReverseGeocodeResult reverse(GeoPoint point, String lang) {
        String normLang = normalizeLang(lang);
        String cacheKey = roundCoord(point.lat()) + "," + roundCoord(point.lng()) + "|" + normLang;
        String formatted = reverseCache.get(cacheKey, k -> fetchReverseAddress(point, normLang));
        if (formatted == null || formatted.isBlank()) {
            formatted = formatCoordinateAddress(point);
        }

        List<EntryPointQueryPort.NearbyEntryPoint> nearby = entryPointPort.findNearby(point, 250, normLang);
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

    private List<PlaceSuggestion> fetchSuggestions(String query, GeoPoint bias, int limit, String lang) {
        String apiKey = properties.geo() != null ? properties.geo().tomtomApiKey() : null;
        if (apiKey != null && !apiKey.isBlank()) {
            List<PlaceSuggestion> tomtom = queryTomTomSearch(query, bias, limit, lang, apiKey);
            if (!tomtom.isEmpty()) {
                return tomtom;
            }
        }
        List<PlaceSuggestion> nominatim = queryNominatimSearch(query, limit, lang);
        if (!nominatim.isEmpty()) {
            return nominatim;
        }
        return localFallbackSuggestions(query, limit, lang);
    }

    private List<PlaceSuggestion> queryTomTomSearch(
            String query, GeoPoint bias, int limit, String lang, String apiKey
    ) {
        try {
            double lat = bias != null ? bias.lat() : 42.8746;
            double lng = bias != null ? bias.lng() : 74.5698;
            String url = UriComponentsBuilder
                    .fromUriString("https://api.tomtom.com/search/2/search/{q}.json")
                    .queryParam("key", apiKey)
                    .queryParam("countrySet", "KG")
                    .queryParam("lat", lat)
                    .queryParam("lon", lng)
                    .queryParam("limit", limit)
                    .queryParam("language", "ky".equals(lang) ? "ru-RU" : "en-US")
                    .buildAndExpand(query)
                    .toUriString();
            JsonNode root = restClient.get().uri(url).retrieve().body(JsonNode.class);
            if (root == null || !root.has("results")) {
                return List.of();
            }
            List<PlaceSuggestion> out = new ArrayList<>();
            for (JsonNode r : root.path("results")) {
                double rLat = r.path("position").path("lat").asDouble();
                double rLng = r.path("position").path("lon").asDouble();
                GeoPoint p = new GeoPoint(rLat, rLng);
                if (!p.isWithinBishkek()) {
                    continue;
                }
                String title = r.path("poi").path("name").asText(r.path("address").path("freeformAddress").asText("Bishkek"));
                String subtitle = r.path("address").path("freeformAddress").asText("Bishkek, Kyrgyzstan");
                out.add(new PlaceSuggestion(
                        "tomtom_" + r.path("id").asText(String.valueOf(out.size())),
                        title,
                        subtitle,
                        rLat,
                        rLng,
                        matchNearbyEntryPoints(p, lang)
                ));
            }
            return out;
        } catch (Exception ex) {
            log.warn("TomTom search proxy failed, falling back to Nominatim/local: {}", ex.getClass().getSimpleName());
            return List.of();
        }
    }

    private List<PlaceSuggestion> queryNominatimSearch(String query, int limit, String lang) {
        if (!nominatimLimiter.tryConsume(1)) {
            return List.of();
        }
        try {
            String url = UriComponentsBuilder
                    .fromUriString("https://nominatim.openstreetmap.org/search")
                    .queryParam("q", query + ", Bishkek")
                    .queryParam("format", "jsonv2")
                    .queryParam("countrycodes", "kg")
                    .queryParam("viewbox", BISHKEK_DEFAULT_VIEWBOX)
                    .queryParam("bounded", 1)
                    .queryParam("limit", limit)
                    .queryParam("accept-language", lang)
                    .build()
                    .toUriString();
            String ua = properties.geo() != null && properties.geo().nominatimUserAgent() != null
                    ? properties.geo().nominatimUserAgent()
                    : "TulparBishkekBackend/1.0";
            JsonNode arr = restClient.get()
                    .uri(url)
                    .header("User-Agent", ua)
                    .retrieve()
                    .body(JsonNode.class);
            if (arr == null || !arr.isArray()) {
                return List.of();
            }
            List<PlaceSuggestion> out = new ArrayList<>();
            for (JsonNode n : arr) {
                double rLat = Double.parseDouble(n.path("lat").asText());
                double rLng = Double.parseDouble(n.path("lon").asText());
                GeoPoint p = new GeoPoint(rLat, rLng);
                if (!p.isWithinBishkek()) {
                    continue;
                }
                String display = n.path("display_name").asText("Bishkek");
                String title = n.path("name").asText("");
                if (title.isBlank()) {
                    int comma = display.indexOf(',');
                    title = comma > 0 ? display.substring(0, comma) : display;
                }
                out.add(new PlaceSuggestion(
                        "osm_" + n.path("place_id").asText(),
                        title,
                        display,
                        rLat,
                        rLng,
                        matchNearbyEntryPoints(p, lang)
                ));
            }
            return out;
        } catch (Exception ex) {
            log.debug("Nominatim search unavailable, using local EntryPoint fallback: {}", ex.getMessage());
            return List.of();
        }
    }

    private String fetchReverseAddress(GeoPoint point, String lang) {
        String apiKey = properties.geo() != null ? properties.geo().tomtomApiKey() : null;
        if (apiKey != null && !apiKey.isBlank()) {
            try {
                String url = UriComponentsBuilder
                        .fromUriString("https://api.tomtom.com/search/2/reverseGeocode/{lat},{lng}.json")
                        .queryParam("key", apiKey)
                        .buildAndExpand(point.lat(), point.lng())
                        .toUriString();
                JsonNode root = restClient.get().uri(url).retrieve().body(JsonNode.class);
                JsonNode addresses = root != null ? root.path("addresses") : null;
                if (addresses != null && addresses.isArray() && !addresses.isEmpty()) {
                    String addr = addresses.get(0).path("address").path("freeformAddress").asText(null);
                    if (addr != null && !addr.isBlank()) {
                        return addr;
                    }
                }
            } catch (Exception ex) {
                log.warn("TomTom reverse geocode failed: {}", ex.getClass().getSimpleName());
            }
        }
        if (nominatimLimiter.tryConsume(1)) {
            try {
                String url = UriComponentsBuilder
                        .fromUriString("https://nominatim.openstreetmap.org/reverse")
                        .queryParam("lat", point.lat())
                        .queryParam("lon", point.lng())
                        .queryParam("format", "jsonv2")
                        .queryParam("accept-language", lang)
                        .build()
                        .toUriString();
                String ua = properties.geo() != null && properties.geo().nominatimUserAgent() != null
                        ? properties.geo().nominatimUserAgent()
                        : "TulparBishkekBackend/1.0";
                JsonNode root = restClient.get().uri(url).header("User-Agent", ua).retrieve().body(JsonNode.class);
                if (root != null && root.has("display_name")) {
                    return root.path("display_name").asText();
                }
            } catch (Exception ex) {
                log.debug("Nominatim reverse unavailable: {}", ex.getMessage());
            }
        }
        return formatCoordinateAddress(point);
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
        return entryPointPort.findNearby(point, 250, lang).stream()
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
