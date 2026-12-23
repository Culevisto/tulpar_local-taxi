package kg.tulpar.sharing.api;

import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.sharing.application.ShareTripService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trips")
public class ShareTripController {

    private final ShareTripService shareTripService;

    public ShareTripController(ShareTripService shareTripService) {
        this.shareTripService = shareTripService;
    }

    @PostMapping("/{tripId}/share")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('COMMUTER')")
    public ShareTripService.CreateShareResponse createShare(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId
    ) {
        return shareTripService.createShareLink(tripId, principal.subjectId());
    }

    @DeleteMapping("/{tripId}/share")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('COMMUTER')")
    public void revokeShare(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId
    ) {
        shareTripService.revokeShareLinks(tripId, principal.subjectId());
    }

    @GetMapping("/track/{token}")
    public ShareTripService.PublicTrackResponse getPublicTrack(@PathVariable String token) {
        return shareTripService.getPublicTrack(token);
    }
}
