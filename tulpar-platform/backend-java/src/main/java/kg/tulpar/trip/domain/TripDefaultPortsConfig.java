package kg.tulpar.trip.domain;

import kg.tulpar.common.domain.enums.ComplaintStatus;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.PaymentStatus;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Configuration
public class TripDefaultPortsConfig {

    private static final int DEFAULT_DISPATCH_OFFER_TIMEOUT_SECONDS = 20;

    public record PaymentSummary(UUID paymentId, PaymentStatus status) {
    }

    public record PaymentAdminSnapshot(
            UUID paymentId,
            PaymentMethod method,
            PaymentStatus status,
            long amountMinorUnits,
            String currency,
            String providerRef,
            Instant paidAt
    ) {
    }

    public record RatingSummarySnapshot(
            UUID id,
            UUID raterId,
            UUID rateeId,
            String direction,
            int score,
            String comment,
            Instant createdAt
    ) {
    }

    public record ComplaintSummarySnapshot(
            UUID id,
            UUID reporterId,
            UUID reportedUserId,
            String category,
            String description,
            ComplaintStatus status,
            String resolutionNote,
            Instant createdAt
    ) {
    }

    public record ShareTripSummary(boolean active, String shareUrl, Instant expiresAt) {
    }

    public interface TripPaymentSnapshotPort {
        Optional<PaymentSummary> findByTripId(UUID tripId);

        default Optional<PaymentAdminSnapshot> findDetailByTripId(UUID tripId) {
            return Optional.empty();
        }
    }

    public interface TripShareSnapshotPort {
        Optional<ShareTripSummary> findActiveByTripId(UUID tripId);
    }

    public interface TripRatingSnapshotPort {
        boolean hasSubmittedRating(UUID tripId, UUID raterId);

        default List<RatingSummarySnapshot> findRatingsByTripId(UUID tripId) {
            return List.of();
        }

        default List<ComplaintSummarySnapshot> findComplaintsByTripId(UUID tripId) {
            return List.of();
        }
    }

    @Bean
    @ConditionalOnMissingBean(DispatchSettingsPort.class)
    public DispatchSettingsPort defaultDispatchSettingsPort() {
        return () -> DEFAULT_DISPATCH_OFFER_TIMEOUT_SECONDS;
    }

    @Bean
    @ConditionalOnMissingBean(TripPaymentSnapshotPort.class)
    public TripPaymentSnapshotPort defaultTripPaymentSnapshotPort() {
        return tripId -> Optional.empty();
    }

    @Bean
    @ConditionalOnMissingBean(TripShareSnapshotPort.class)
    public TripShareSnapshotPort defaultTripShareSnapshotPort() {
        return tripId -> Optional.empty();
    }

    @Bean
    @ConditionalOnMissingBean(TripRatingSnapshotPort.class)
    public TripRatingSnapshotPort defaultTripRatingSnapshotPort() {
        return (tripId, raterId) -> false;
    }

    @Bean
    @ConditionalOnMissingBean(ShareTokenValidationPort.class)
    public ShareTokenValidationPort defaultShareTokenValidationPort() {
        return rawShareToken -> Optional.empty();
    }
}
