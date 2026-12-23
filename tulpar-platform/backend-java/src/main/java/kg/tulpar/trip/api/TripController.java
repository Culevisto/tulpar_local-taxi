package kg.tulpar.trip.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.trip.application.DispatchOfferResponseService;
import kg.tulpar.trip.application.TripCancellationService;
import kg.tulpar.trip.application.TripCreationService;
import kg.tulpar.trip.application.TripProgressionService;
import kg.tulpar.trip.application.TripReadService;
import kg.tulpar.trip.domain.TripModels;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/trips")
public class TripController {

    public record CreateTripRequest(
            @NotNull UUID quoteId,
            @NotNull PaymentMethod paymentMethod,
            @Size(max = 300) String comment
    ) {
    }

    public record CancelTripRequest(@NotBlank @Size(max = 300) String reason) {
    }

    public record DeclineOfferRequest(@Size(max = 120) String reason) {
    }

    public record TransitionStatusRequest(
            @NotNull TripStatus targetStatus,
            Double lat,
            Double lng
    ) {
    }

    private final TripCreationService creationService;
    private final TripReadService readService;
    private final TripCancellationService cancellationService;
    private final TripProgressionService progressionService;
    private final DispatchOfferResponseService offerResponseService;

    public TripController(
            TripCreationService creationService,
            TripReadService readService,
            TripCancellationService cancellationService,
            TripProgressionService progressionService,
            DispatchOfferResponseService offerResponseService
    ) {
        this.creationService = creationService;
        this.readService = readService;
        this.cancellationService = cancellationService;
        this.progressionService = progressionService;
        this.offerResponseService = offerResponseService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('COMMUTER')")
    public TripModels.TripView createTrip(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody CreateTripRequest request
    ) {
        return creationService.createTrip(
                principal.subjectId(),
                request.quoteId(),
                request.paymentMethod(),
                request.comment(),
                idempotencyKey
        );
    }

    @GetMapping("/active")
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
    public ResponseEntity<TripModels.TripView> getActiveTrip(
            @AuthenticationPrincipal AuthenticatedPrincipal principal
    ) {
        return readService.getActiveTrip(principal.subjectId())
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
    public CursorPage<TripModels.TripSummaryView> listMyTrips(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @RequestParam(required = false) TripStatus status,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return readService.listMyTrips(principal.subjectId(), status, cursor, limit);
    }

    @GetMapping("/{tripId}")
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
    public TripModels.TripView getTrip(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId
    ) {
        return readService.getTripForParticipant(tripId, principal.subjectId());
    }

    @PostMapping("/{tripId}/cancel")
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
    public TripModels.TripView cancelTrip(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @Valid @RequestBody CancelTripRequest request
    ) {
        return cancellationService.cancelTrip(
                tripId,
                principal.subjectId(),
                principal.role().name(),
                request.reason()
        );
    }

    @PostMapping("/{tripId}/offers/{offerId}/accept")
    @PreAuthorize("hasRole('DRIVER')")
    public TripModels.TripView acceptOffer(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @PathVariable UUID offerId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return offerResponseService.acceptOffer(tripId, offerId, principal.subjectId(), idempotencyKey);
    }

    @PostMapping("/{tripId}/offers/{offerId}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('DRIVER')")
    public void declineOffer(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @PathVariable UUID offerId,
            @RequestBody(required = false) DeclineOfferRequest request
    ) {
        offerResponseService.declineOffer(
                tripId, offerId, principal.subjectId(), request != null ? request.reason() : null);
    }

    @PostMapping("/{tripId}/status")
    @PreAuthorize("hasRole('DRIVER')")
    public TripModels.TripView transitionStatus(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @Valid @RequestBody TransitionStatusRequest request
    ) {
        return progressionService.transitionStatusByDriver(
                tripId, principal.subjectId(), request.targetStatus(), request.lat(), request.lng());
    }

    @PostMapping("/{tripId}/stops/{stopId}/complete")
    @PreAuthorize("hasRole('DRIVER')")
    public TripModels.TripView completeStop(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @PathVariable UUID stopId
    ) {
        return progressionService.completeStopByDriver(tripId, stopId, principal.subjectId());
    }
}
