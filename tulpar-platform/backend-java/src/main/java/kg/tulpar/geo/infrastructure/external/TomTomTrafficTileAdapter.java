package kg.tulpar.geo.infrastructure.external;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.MeterRegistry;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.geo.domain.TrafficTilePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.Base64;

@Component
public class TomTomTrafficTileAdapter implements TrafficTilePort {

    private static final Logger log = LoggerFactory.getLogger(TomTomTrafficTileAdapter.class);
    private static final Duration CACHE_TTL = Duration.ofSeconds(60);
    private static final Duration FALLBACK_COOLDOWN_TTL = Duration.ofSeconds(10);
    private static final int MAX_CACHE_TILES = 2000;
    // Valid 1x1 transparent PNG bytes so MapLibre overlay degrades invisibly offline.
    private static final byte[] TRANSPARENT_PNG = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAASUVORK5CYII="
    );

    private final RestClient restClient;
    private final String apiKey;
    private final MeterRegistry meterRegistry;
    private final Cache<String, TilePayload> tileCache = Caffeine.newBuilder()
            .expireAfterWrite(CACHE_TTL)
            .maximumSize(MAX_CACHE_TILES)
            .build();
    private final Cache<String, TilePayload> negativeCache = Caffeine.newBuilder()
            .expireAfterWrite(FALLBACK_COOLDOWN_TTL)
            .maximumSize(MAX_CACHE_TILES)
            .build();

    public TomTomTrafficTileAdapter(TulparProperties properties, MeterRegistry meterRegistry) {
        this.apiKey = properties.geo() != null && properties.geo().tomtomApiKey() != null
                ? properties.geo().tomtomApiKey().trim()
                : "";
        this.meterRegistry = meterRegistry;

        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofMillis(1500));
        rf.setReadTimeout(Duration.ofMillis(2500));
        this.restClient = RestClient.builder()
                .baseUrl("https://api.tomtom.com")
                .requestFactory(rf)
                .build();
    }

    @Override
    public TilePayload fetchFlowTile(int z, int x, int y) {
        String key = z + ":" + x + ":" + y;
        TilePayload cached = tileCache.getIfPresent(key);
        if (cached != null) {
            return cached;
        }
        if (apiKey.isEmpty()) {
            return new TilePayload(TRANSPARENT_PNG, TrafficSource.SYNTHETIC_FALLBACK);
        }
        TilePayload recentFallback = negativeCache.getIfPresent(key);
        if (recentFallback != null) {
            return recentFallback;
        }

        try {
            byte[] png = restClient.get()
                    .uri("/traffic/map/4/tile/flow/relative/{z}/{x}/{y}.png?tileSize=256&key={key}",
                            z, x, y, apiKey)
                    .retrieve()
                    .body(byte[].class);
            if (png != null && png.length > 0) {
                meterRegistry.counter("tulpar.tomtom.requests", "endpoint", "traffic_tile", "status", "ok").increment();
                TilePayload payload = new TilePayload(png, TrafficSource.TOMTOM_LIVE);
                tileCache.put(key, payload);
                return payload;
            }
        } catch (RuntimeException ex) {
            meterRegistry.counter("tulpar.tomtom.requests", "endpoint", "traffic_tile", "status", "error").increment();
            // Log only exception type to ensure ?key=<TOMTOM_API_KEY> from URL cannot appear in logs.
            log.warn("TomTom traffic tile proxy error for {}/{}/{}: {}", z, x, y, ex.getClass().getSimpleName());
        }
        TilePayload fallback = new TilePayload(TRANSPARENT_PNG, TrafficSource.SYNTHETIC_FALLBACK);
        negativeCache.put(key, fallback);
        return fallback;
    }
}
