package kg.tulpar.trip.api;

import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.trip.application.ActiveOfferQueryService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/drivers/me")
public class DriverOfferController {

    private final ActiveOfferQueryService activeOfferQueryService;

    public DriverOfferController(ActiveOfferQueryService activeOfferQueryService) {
        this.activeOfferQueryService = activeOfferQueryService;
    }

    @GetMapping("/offer")
    @PreAuthorize("hasRole('DRIVER')")
    public ResponseEntity<ActiveOfferQueryService.ActiveOfferView> getActiveOffer(
            @AuthenticationPrincipal AuthenticatedPrincipal principal
    ) {
        return activeOfferQueryService.getActiveOfferForDriver(principal.subjectId())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
