package kg.tulpar.sharing.application;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import kg.tulpar.common.infrastructure.TulparProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * Shared in-memory active share-token lookup and public URL builder.
 */
@Component
public class ActiveShareTokenStore {

    static final Duration SHARE_TTL = Duration.ofHours(4);

    private final String baseUrl;
    private final Cache<UUID, String> activeTokensByTrip = Caffeine.newBuilder()
            .expireAfterWrite(SHARE_TTL)
            .maximumSize(5000)
            .build();

    public ActiveShareTokenStore(TulparProperties properties) {
        String configured = properties.publicTrackBaseUrl();
        this.baseUrl = (configured == null || configured.isBlank())
                ? "https://tulpar.kg/track"
                : configured.replaceAll("/+$", "");
    }

    public void put(UUID tripId, String rawToken) {
        activeTokensByTrip.put(tripId, rawToken);
    }

    public String getIfPresent(UUID tripId) {
        return activeTokensByTrip.getIfPresent(tripId);
    }

    public void invalidate(UUID tripId) {
        activeTokensByTrip.invalidate(tripId);
    }

    public String buildShareUrl(String rawToken) {
        return baseUrl + "/" + rawToken;
    }
}
