package kg.tulpar.geo.api;

import kg.tulpar.geo.application.GeoQueryService;
import kg.tulpar.geo.application.TrafficTileService;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.geo.domain.GeocodingPort;
import kg.tulpar.geo.domain.TrafficTilePort;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/v1")
public class GeoController {

    public record ItemsResponse<T>(List<T> items) {
    }

    private final GeoQueryService geoQueryService;
    private final TrafficTileService trafficTileService;

    public GeoController(GeoQueryService geoQueryService, TrafficTileService trafficTileService) {
        this.geoQueryService = geoQueryService;
        this.trafficTileService = trafficTileService;
    }

    @GetMapping("/geo/search")
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER', 'MANAGER', 'ADMIN')")
    public ItemsResponse<GeocodingPort.PlaceSuggestion> search(
            @RequestParam String q,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng,
            @RequestParam(required = false) Integer limit,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, defaultValue = "en") String acceptLanguage
    ) {
        return new ItemsResponse<>(geoQueryService.search(q, lat, lng, limit, acceptLanguage));
    }

    @GetMapping("/geo/reverse")
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER', 'MANAGER', 'ADMIN')")
    public GeocodingPort.ReverseGeocodeResult reverse(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, defaultValue = "en") String acceptLanguage
    ) {
        return geoQueryService.reverse(lat, lng, acceptLanguage);
    }

    @GetMapping("/entry-points/nearby")
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
    public ItemsResponse<EntryPointQueryPort.NearbyEntryPoint> nearbyEntryPoints(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(required = false) Integer radiusMeters,
            @RequestHeader(value = HttpHeaders.ACCEPT_LANGUAGE, defaultValue = "en") String acceptLanguage
    ) {
        return new ItemsResponse<>(geoQueryService.nearbyEntryPoints(lat, lng, radiusMeters, acceptLanguage));
    }

    @GetMapping(value = "/traffic/tiles/{z}/{x}/{y}.png", produces = MediaType.IMAGE_PNG_VALUE)
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER', 'MANAGER', 'ADMIN')")
    public ResponseEntity<byte[]> trafficFlowTile(
            @PathVariable int z,
            @PathVariable int x,
            @PathVariable int y
    ) {
        TrafficTilePort.TilePayload payload = trafficTileService.getFlowTile(z, x, y);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(60, TimeUnit.SECONDS).cachePublic())
                .header("X-Traffic-Source", payload.trafficSource().name())
                .contentType(MediaType.IMAGE_PNG)
                .body(payload.pngBytes());
    }
}
