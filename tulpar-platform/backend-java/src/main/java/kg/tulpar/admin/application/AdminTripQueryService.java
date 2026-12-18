package kg.tulpar.admin.application;

import kg.tulpar.trip.domain.TripAdminPort;
import kg.tulpar.trip.domain.TripDefaultPortsConfig;
import kg.tulpar.trip.domain.TripModels;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Admin read-only orchestrator composing full trip inspection details downward from trip, payment, and rating ports.
 */
@Service
public class AdminTripQueryService {

    public record TripAdminDetail(
            TripModels.TripView trip,
            List<TripAdminPort.TripEventView> events,
            TripDefaultPortsConfig.PaymentAdminSnapshot payment,
            List<TripDefaultPortsConfig.RatingSummarySnapshot> ratings,
            List<TripDefaultPortsConfig.ComplaintSummarySnapshot> complaints
    ) {
    }

    private final TripAdminPort tripAdminPort;
    private final TripDefaultPortsConfig.TripPaymentSnapshotPort paymentSnapshotPort;
    private final TripDefaultPortsConfig.TripRatingSnapshotPort ratingSnapshotPort;

    public AdminTripQueryService(
            TripAdminPort tripAdminPort,
            TripDefaultPortsConfig.TripPaymentSnapshotPort paymentSnapshotPort,
            TripDefaultPortsConfig.TripRatingSnapshotPort ratingSnapshotPort
    ) {
        this.tripAdminPort = tripAdminPort;
        this.paymentSnapshotPort = paymentSnapshotPort;
        this.ratingSnapshotPort = ratingSnapshotPort;
    }

    @Transactional(readOnly = true)
    public TripAdminDetail getTripDetail(UUID tripId) {
        TripAdminPort.TripCoreAdminDetail core = tripAdminPort.getTripCoreDetail(tripId);
        return new TripAdminDetail(
                core.trip(),
                core.events(),
                paymentSnapshotPort.findDetailByTripId(tripId).orElse(null),
                ratingSnapshotPort.findRatingsByTripId(tripId),
                ratingSnapshotPort.findComplaintsByTripId(tripId)
        );
    }
}
