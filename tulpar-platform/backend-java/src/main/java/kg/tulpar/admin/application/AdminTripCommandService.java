package kg.tulpar.admin.application;

import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.domain.TripAdminPort;
import kg.tulpar.trip.domain.TripModels;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class AdminTripCommandService {

    private final TripAdminPort tripAdminPort;

    public AdminTripCommandService(TripAdminPort tripAdminPort) {
        this.tripAdminPort = tripAdminPort;
    }

    @Transactional(readOnly = true)
    public CursorPage<TripModels.TripSummaryView> listTrips(
            TripStatus status, OrderType orderType, Instant from, Instant to,
            String search, String cursor, Integer limit
    ) {
        return tripAdminPort.listTrips(status, orderType, from, to, search, cursor, limit);
    }

    @Transactional
    @AuditedAction(action = "FORCE_CANCEL_TRIP", targetType = "TRIP")
    public TripModels.TripView forceCancelTrip(UUID tripId, UUID staffId, String staffRole, String reason) {
        AuditContext.set(tripId, reason, null);
        return tripAdminPort.forceCancelTrip(tripId, staffId, staffRole, reason);
    }
}
