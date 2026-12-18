package kg.tulpar.payment.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.payment.application.PaymentService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class PaymentController {

    public record MockConfirmRequest(@NotBlank String outcome) {
    }

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping("/trips/{tripId}/payment/qr-intent")
    @PreAuthorize("hasRole('COMMUTER')")
    public PaymentService.QrIntentResponse createQrIntent(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return paymentService.createQrIntent(tripId, principal.subjectId(), idempotencyKey);
    }

    @PostMapping("/payments/{paymentId}/mock-confirm")
    @PreAuthorize("hasRole('COMMUTER')")
    public PaymentService.MockConfirmResponse confirmMockQr(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID paymentId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody MockConfirmRequest request
    ) {
        return paymentService.confirmMockQr(paymentId, principal.subjectId(), request.outcome(), idempotencyKey);
    }

    @PostMapping("/trips/{tripId}/payment/confirm-cash")
    @PreAuthorize("hasRole('DRIVER')")
    public PaymentService.CashConfirmResponse confirmCash(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return paymentService.confirmCash(tripId, principal.subjectId(), idempotencyKey);
    }
}
