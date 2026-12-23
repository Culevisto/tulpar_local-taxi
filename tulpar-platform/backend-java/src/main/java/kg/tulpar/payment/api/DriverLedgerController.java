package kg.tulpar.payment.api;

import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.payment.application.DriverLedgerQueryService;
import kg.tulpar.payment.domain.PaymentModels;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/drivers/me/ledger")
@PreAuthorize("hasRole('DRIVER')")
public class DriverLedgerController {

    private final DriverLedgerQueryService ledgerQueryService;

    public DriverLedgerController(DriverLedgerQueryService ledgerQueryService) {
        this.ledgerQueryService = ledgerQueryService;
    }

    @GetMapping
    public PaymentModels.DriverLedgerResponse getMyLedger(
            @AuthenticationPrincipal AuthenticatedPrincipal principal,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        return ledgerQueryService.getDriverLedger(principal.subjectId(), cursor, limit, from, to);
    }
}
