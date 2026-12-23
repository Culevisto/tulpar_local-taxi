package kg.tulpar.geo.infrastructure.external;

import com.fasterxml.jackson.databind.JsonNode;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.infrastructure.TulparProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Component
public class TomTomGeocodingProvider implements GeocodingProvider {

    private static final Logger log = LoggerFactory.getLogger(TomTomGeocodingProvider.class);

    private final TulparProperties properties;
    private final RestClient restClient;

    public TomTomGeocodingProvider(TulparProperties properties) {
        this.properties = properties;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public int order() {
        return 1;
    }

    @Override
    public List<RawPlaceCandidate> search(String query, GeoPoint bias, int limit, String lang) {
        String apiKey = configuredApiKey();
        if (apiKey == null) {
            return List.of();
        }
        try {
            double lat = bias != null ? bias.lat() : 42.8746;
            double lng = bias != null ? bias.lng() : 74.5698;
            URI uri = UriComponentsBuilder
                    .fromUriString("https://api.tomtom.com/search/2/search/{q}.json")
                    .queryParam("key", apiKey)
                    .queryParam("countrySet", "KG")
                    .queryParam("lat", lat)
                    .queryParam("lon", lng)
                    .queryParam("limit", limit)
                    .queryParam("language", "ky".equals(lang) ? "ru-RU" : "en-US")
                    .buildAndExpand(query)
                    .encode()
                    .toUri();
            JsonNode root = restClient.get().uri(uri).retrieve().body(JsonNode.class);
            if (root == null || !root.has("results")) {
                return List.of();
            }
            List<RawPlaceCandidate> out = new ArrayList<>();
            for (JsonNode r : root.path("results")) {
                double rLat = r.path("position").path("lat").asDouble(Double.NaN);
                double rLng = r.path("position").path("lon").asDouble(Double.NaN);
                if (!Double.isFinite(rLat) || !Double.isFinite(rLng)) {
                    continue;
                }
                GeoPoint p = new GeoPoint(rLat, rLng);
                if (!p.isWithinBishkek()) {
                    continue;
                }
                String title = r.path("poi").path("name")
                        .asText(r.path("address").path("freeformAddress").asText("Bishkek"));
                String subtitle = r.path("address").path("freeformAddress").asText("Bishkek, Kyrgyzstan");
                out.add(new RawPlaceCandidate(
                        "tomtom_" + r.path("id").asText(String.valueOf(out.size())),
                        title,
                        subtitle,
                        p
                ));
            }
            return out;
        } catch (Exception ex) {
            log.warn("TomTom search proxy failed, falling back: {}", ex.getClass().getSimpleName());
            return List.of();
        }
    }

    @Override
    public Optional<String> reverse(GeoPoint point, String lang) {
        String apiKey = configuredApiKey();
        if (apiKey == null) {
            return Optional.empty();
        }
        try {
            URI uri = UriComponentsBuilder
                    .fromUriString("https://api.tomtom.com/search/2/reverseGeocode/{lat},{lng}.json")
                    .queryParam("key", apiKey)
                    .buildAndExpand(point.lat(), point.lng())
                    .encode()
                    .toUri();
            JsonNode root = restClient.get().uri(uri).retrieve().body(JsonNode.class);
            JsonNode addresses = root != null ? root.path("addresses") : null;
            if (addresses != null && addresses.isArray() && !addresses.isEmpty()) {
                String addr = addresses.get(0).path("address").path("freeformAddress").asText(null);
                if (addr != null && !addr.isBlank()) {
                    return Optional.of(addr);
                }
            }
        } catch (Exception ex) {
            log.warn("TomTom reverse geocode failed: {}", ex.getClass().getSimpleName());
        }
        return Optional.empty();
    }

    private String configuredApiKey() {
        String apiKey = properties.geo() != null ? properties.geo().tomtomApiKey() : null;
        return (apiKey != null && !apiKey.isBlank()) ? apiKey.trim() : null;
    }
}
