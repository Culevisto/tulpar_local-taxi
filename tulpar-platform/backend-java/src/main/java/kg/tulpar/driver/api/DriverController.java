package kg.tulpar.driver.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.driver.application.DriverOnboardingService;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/drivers/me")
@PreAuthorize("hasRole('DRIVER')")
public class DriverController {

    public record VehiclePayload(
            @NotBlank @Size(max = 64) String make,
            @NotBlank @Size(max = 64) String model,
            @Min(1990) @Max(2035) int year,
            @NotBlank @Size(max = 40) String color,
            @NotBlank @Size(max = 32) String plateNumber,
            @NotNull CarClass carClass
    ) {
    }

    public record UpsertProfileRequest(
            @NotBlank @Size(max = 64) String licenseNumber,
            @NotNull @Valid VehiclePayload vehicle
    ) {
    }

    public record AvailabilityRequest(
            @NotNull Boolean online,
            Double lat,
            Double lng
    ) {
    }

    private final DriverOnboardingService driverOnboardingService;

    public DriverController(DriverOnboardingService driverOnboardingService) {
        this.driverOnboardingService = driverOnboardingService;
    }

    @GetMapping
    public DriverOnboardingService.DriverProfileView getMyProfile(
            @AuthenticationPrincipal AuthenticatedPrincipal principal
    ) {
        return driverOnboardingService.getMyProfile(principal.subjectId());
    }

    @PutMapping("/profile")
    public DriverOnboardingService.DriverProfileView upsertMyProfile(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @Valid @RequestBody UpsertProfileRequest request
    ) {
        VehiclePayload vehicle = request.vehicle();
        return driverOnboardingService.upsertMyProfile(
                principal.subjectId(),
                request.licenseNumber().trim(),
                vehicle.make().trim(),
                vehicle.model().trim(),
                vehicle.year(),
                vehicle.color().trim(),
                vehicle.plateNumber().trim(),
                vehicle.carClass()
        );
    }

    @PostMapping("/availability")
    public DriverOnboardingService.AvailabilityView setAvailability(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @Valid @RequestBody AvailabilityRequest request
    ) {
        return driverOnboardingService.setAvailability(
                principal.subjectId(),
                Boolean.TRUE.equals(request.online()),
                request.lat(),
                request.lng()
        );
    }
}
