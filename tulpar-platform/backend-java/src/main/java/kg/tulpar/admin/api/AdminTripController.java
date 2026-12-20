package kg.tulpar.admin.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kg.tulpar.admin.application.AdminTripCommandService;
import kg.tulpar.admin.application.AdminTripQueryService;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.trip.domain.TripModels;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/trips")
@PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
public class AdminTripController {

    public record ForceCancelRequest(@NotBlank @Size(min = 10, max = 500) String reason) {
    }

    private final AdminTripCommandService tripCommandService;
    private final AdminTripQueryService tripQueryService;

    public AdminTripController(
            AdminTripCommandService tripCommandService,
            AdminTripQueryService tripQueryService
    ) {
        this.tripCommandService = tripCommandService;
        this.tripQueryService = tripQueryService;
    }

    @GetMapping
    public CursorPage<TripModels.TripSummaryView> listTrips(
            @RequestParam(required = false) TripStatus status,
            @RequestParam(required = false) OrderType orderType,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return tripCommandService.listTrips(status, orderType, from, to, search, cursor, limit);
    }

    @GetMapping("/{tripId}")
    public AdminTripQueryService.TripAdminDetail getTripDetail(@PathVariable UUID tripId) {
        return tripQueryService.getTripDetail(tripId);
    }

    @PostMapping("/{tripId}/force-cancel")
    public TripModels.TripView forceCancelTrip(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @Valid @RequestBody ForceCancelRequest request
    ) {
        return tripCommandService.forceCancelTrip(
                tripId,
                principal.subjectId(),
                principal.role().name(),
                request.reason()
        );
    }
}
