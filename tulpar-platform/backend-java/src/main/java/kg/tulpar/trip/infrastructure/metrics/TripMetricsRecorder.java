package kg.tulpar.trip.infrastructure.metrics;

import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.MeterRegistry;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.domain.TripQueryPort;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;

@Component
public class TripMetricsRecorder {

    private final MeterRegistry meterRegistry;
    private final TripQueryPort tripQueryPort;
    private final DistributionSummary etaErrorSummary;

    public TripMetricsRecorder(MeterRegistry meterRegistry, TripQueryPort tripQueryPort) {
        this.meterRegistry = meterRegistry;
        this.tripQueryPort = tripQueryPort;
        this.etaErrorSummary = DistributionSummary.builder("tulpar.eta.error.seconds")
                .description("Absolute error in seconds between planned ETA and actual trip duration")
                .register(meterRegistry);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTripCreated(TripDomainEvents.TripCreatedEvent event) {
        tripQueryPort.findAuthorizationSnapshot(event.tripId()).ifPresent(snap ->
                meterRegistry.counter(
                        "tulpar.trips.created.total",
                        "orderType", snap.orderType().name(),
                        "carClass", snap.carClass().name()
                ).increment());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStatusChanged(TripDomainEvents.TripStatusChangedEvent event) {
        if (event.previousStatus() == TripStatus.SEARCHING_DRIVER
                && event.status() == TripStatus.DRIVER_ASSIGNED) {
            meterRegistry.counter("tulpar.dispatch.offer.outcome", "result", "accepted").increment();
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onOfferCancelled(TripDomainEvents.DispatchOfferCancelledEvent event) {
        String outcome = "TIMEOUT".equals(event.reason()) ? "expired" : "cancelled";
        meterRegistry.counter("tulpar.dispatch.offer.outcome", "result", outcome).increment();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTripCompleted(TripDomainEvents.TripCompletedEvent event) {
        tripQueryPort.findAuthorizationSnapshot(event.tripId()).ifPresent(snap -> {
            if (snap.startedAt() != null && snap.completedAt() != null) {
                long actualSeconds = Math.max(0, Duration.between(snap.startedAt(), snap.completedAt()).getSeconds());
                long errorSeconds = Math.abs(actualSeconds - snap.plannedEtaSeconds());
                etaErrorSummary.record(errorSeconds);
            }
        });
    }
}
