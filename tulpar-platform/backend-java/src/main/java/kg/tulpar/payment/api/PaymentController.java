package kg.tulpar.payment.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.payment.application.CashPaymentService;
import kg.tulpar.payment.application.QrPaymentService;
import kg.tulpar.payment.domain.PaymentModels;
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

    private final QrPaymentService qrPaymentService;
    private final CashPaymentService cashPaymentService;

    public PaymentController(QrPaymentService qrPaymentService, CashPaymentService cashPaymentService) {
        this.qrPaymentService = qrPaymentService;
        this.cashPaymentService = cashPaymentService;
    }

    @PostMapping("/trips/{tripId}/payment/qr-intent")
    @PreAuthorize("hasRole('COMMUTER')")
    public PaymentModels.QrIntentResponse createQrIntent(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return qrPaymentService.createQrIntent(tripId, principal.subjectId(), idempotencyKey);
    }

    @PostMapping("/payments/{paymentId}/mock-confirm")
    @PreAuthorize("hasRole('COMMUTER')")
    public PaymentModels.MockConfirmResponse confirmMockQr(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID paymentId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody MockConfirmRequest request
    ) {
        return qrPaymentService.confirmMockQr(paymentId, principal.subjectId(), request.outcome(), idempotencyKey);
    }

    @PostMapping("/trips/{tripId}/payment/confirm-cash")
    @PreAuthorize("hasRole('DRIVER')")
    public PaymentModels.CashConfirmResponse confirmCash(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @PathVariable UUID tripId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        return cashPaymentService.confirmCash(tripId, principal.subjectId(), idempotencyKey);
    }
}
