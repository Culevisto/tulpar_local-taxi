package kg.tulpar.trip.application;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.trip.infrastructure.persistence.DispatchOfferJdbcRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
public class DispatchTimeoutScheduler {

    private static final Logger log = LoggerFactory.getLogger(DispatchTimeoutScheduler.class);
    private static final int BATCH_SIZE = 25;
    private static final long STRANDED_GRACE_SECONDS = 3L;

    private final DispatchOfferJdbcRepository offerRepo;
    private final DispatchOfferExpiryService expiryService;
    private final TimeProvider timeProvider;

    public DispatchTimeoutScheduler(
            DispatchOfferJdbcRepository offerRepo,
            DispatchOfferExpiryService expiryService,
            TimeProvider timeProvider
    ) {
        this.offerRepo = offerRepo;
        this.expiryService = expiryService;
        this.timeProvider = timeProvider;
    }

    @Scheduled(fixedDelay = 1000)
    public void scanAndExpireTimedOutOffers() {
        Instant now = timeProvider.now();
        List<DispatchOfferJdbcRepository.OfferRow> expired = offerRepo.findExpiredPendingOffers(now, BATCH_SIZE);
        for (DispatchOfferJdbcRepository.OfferRow row : expired) {
            try {
                expiryService.expireOfferAndAdvance(row.tripId(), row.id());
            } catch (RuntimeException ex) {
                log.warn("Error expiring offer {} on trip {}: {}", row.id(), row.tripId(), ex.getMessage());
            }
        }

        List<UUID> strandedTripIds = offerRepo.findStrandedSearchingTripIds(
                now.minusSeconds(STRANDED_GRACE_SECONDS), BATCH_SIZE);
        for (UUID tripId : strandedTripIds) {
            try {
                expiryService.recoverStrandedSearchingTrip(tripId);
            } catch (RuntimeException ex) {
                log.warn("Error recovering stranded SEARCHING_DRIVER trip {}: {}", tripId, ex.getMessage());
            }
        }
    }
}
