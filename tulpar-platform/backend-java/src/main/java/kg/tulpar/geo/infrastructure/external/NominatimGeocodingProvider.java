package kg.tulpar.geo.infrastructure.external;

import com.fasterxml.jackson.databind.JsonNode;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TulparException;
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
public class NominatimGeocodingProvider implements GeocodingProvider {

    private static final Logger log = LoggerFactory.getLogger(NominatimGeocodingProvider.class);
    private static final String BISHKEK_DEFAULT_VIEWBOX = "74.40,42.98,74.75,42.75";

    private final TulparProperties properties;
    private final RestClient restClient;
    private final Bucket nominatimLimiter = Bucket.builder()
            .addLimit(Bandwidth.builder().capacity(1).refillGreedy(1, Duration.ofSeconds(1)).build())
            .build();

    public NominatimGeocodingProvider(TulparProperties properties) {
        this.properties = properties;
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(2));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public int order() {
        return 2;
    }

    @Override
    public List<RawPlaceCandidate> search(String query, GeoPoint bias, int limit, String lang) {
        if (!nominatimLimiter.tryConsume(1)) {
            return List.of();
        }
        try {
            URI uri = UriComponentsBuilder
                    .fromUriString("https://nominatim.openstreetmap.org/search")
                    .queryParam("q", query + ", Bishkek")
                    .queryParam("format", "jsonv2")
                    .queryParam("countrycodes", "kg")
                    .queryParam("viewbox", BISHKEK_DEFAULT_VIEWBOX)
                    .queryParam("bounded", 1)
                    .queryParam("limit", limit)
                    .queryParam("accept-language", lang)
                    .build()
                    .encode()
                    .toUri();
            JsonNode arr = restClient.get()
                    .uri(uri)
                    .header("User-Agent", userAgent())
                    .retrieve()
                    .body(JsonNode.class);
            if (arr == null || !arr.isArray()) {
                return List.of();
            }
            List<RawPlaceCandidate> out = new ArrayList<>();
            for (JsonNode n : arr) {
                parseCandidate(n).ifPresent(out::add);
            }
            return out;
        } catch (Exception ex) {
            log.debug("Nominatim search unavailable: {}", ex.getClass().getSimpleName());
            return List.of();
        }
    }

    @Override
    public Optional<String> reverse(GeoPoint point, String lang) {
        if (!nominatimLimiter.tryConsume(1)) {
            return Optional.empty();
        }
        try {
            URI uri = UriComponentsBuilder
                    .fromUriString("https://nominatim.openstreetmap.org/reverse")
                    .queryParam("lat", point.lat())
                    .queryParam("lon", point.lng())
                    .queryParam("format", "jsonv2")
                    .queryParam("accept-language", lang)
                    .build()
                    .encode()
                    .toUri();
            JsonNode root = restClient.get()
                    .uri(uri)
                    .header("User-Agent", userAgent())
                    .retrieve()
                    .body(JsonNode.class);
            if (root != null && root.has("display_name")) {
                String addr = root.path("display_name").asText();
                if (!addr.isBlank()) {
                    return Optional.of(addr);
                }
            }
        } catch (Exception ex) {
            log.debug("Nominatim reverse unavailable: {}", ex.getClass().getSimpleName());
        }
        return Optional.empty();
    }

    private Optional<RawPlaceCandidate> parseCandidate(JsonNode n) {
        try {
            double rLat = Double.parseDouble(n.path("lat").asText());
            double rLng = Double.parseDouble(n.path("lon").asText());
            GeoPoint p = new GeoPoint(rLat, rLng);
            if (!p.isWithinBishkek()) {
                return Optional.empty();
            }
            String display = n.path("display_name").asText("Bishkek");
            String title = n.path("name").asText("");
            if (title.isBlank()) {
                int comma = display.indexOf(',');
                title = comma > 0 ? display.substring(0, comma) : display;
            }
            return Optional.of(new RawPlaceCandidate(
                    "osm_" + n.path("place_id").asText(),
                    title,
                    display,
                    p
            ));
        } catch (NumberFormatException | TulparException ex) {
            return Optional.empty();
        }
    }

    private String userAgent() {
        return properties.geo() != null && properties.geo().nominatimUserAgent() != null
                ? properties.geo().nominatimUserAgent()
                : "TulparBishkekBackend/1.0";
    }
}
