package kg.tulpar.rating.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.rating.application.RatingAndComplaintService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class RatingController {

    public record SubmitRatingRequest(
            @Min(1) @Max(5) int score,
            @Size(max = 500) String comment
    ) {
    }

    public record CreateComplaintRequest(
            @NotNull UUID tripId,
            @NotBlank @Size(max = 32) String category,
            @NotBlank @Size(min = 5, max = 2000) String description
    ) {
    }

    private final RatingAndComplaintService service;

    public RatingController(RatingAndComplaintService service) {
        this.service = service;
    }

    @PostMapping("/trips/{tripId}/ratings")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
    public RatingAndComplaintService.RatingResponse submitRating(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @Valid @RequestBody SubmitRatingRequest request
    ) {
        return service.submitRating(tripId, principal.subjectId(), request.score(), request.comment());
    }

    @PostMapping("/complaints")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('COMMUTER', 'DRIVER')")
    public RatingAndComplaintService.ComplaintCreateResponse createComplaint(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @Valid @RequestBody CreateComplaintRequest request
    ) {
        return service.createComplaint(
                request.tripId(), principal.subjectId(), request.category(), request.description());
    }
}
