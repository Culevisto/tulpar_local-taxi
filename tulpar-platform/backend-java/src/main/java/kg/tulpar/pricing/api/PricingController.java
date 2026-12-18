package kg.tulpar.pricing.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.pricing.application.PricingService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/pricing")
@PreAuthorize("hasRole('COMMUTER')")
public class PricingController {

    public record QuoteStopRequest(
            int sequence,
            @NotNull StopType type,
            @NotNull Double lat,
            @NotNull Double lng,
            @NotBlank @Size(max = 240) String address,
            UUID entryPointId
    ) {
    }

    public record CreateQuoteRequest(
            @NotNull OrderType orderType,
            UUID organizationId,
            boolean womenOnly,
            CarClass carClass,
            @NotEmpty @Size(min = 2, max = 4) @Valid List<QuoteStopRequest> stops
    ) {
    }

    private final PricingService pricingService;

    public PricingController(PricingService pricingService) {
        this.pricingService = pricingService;
    }

    @PostMapping("/quote")
    public PricingService.QuoteResponse createQuote(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @Valid @RequestBody CreateQuoteRequest request
    ) {
        List<PricingService.QuoteStopInput> stops = request.stops().stream()
                .map(s -> new PricingService.QuoteStopInput(
                        s.sequence(), s.type(), s.lat(), s.lng(), s.address(), s.entryPointId()))
                .toList();
        return pricingService.createQuote(
                principal.subjectId(),
                request.orderType(),
                request.organizationId(),
                request.womenOnly(),
                request.carClass(),
                stops
        );
    }
}
