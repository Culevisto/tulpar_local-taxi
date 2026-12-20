package kg.tulpar.trip.application;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.domain.TripAdminPort;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class TripAdminService implements TripAdminPort {

    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final TripAssembler tripAssembler;
    private final TripCancellationService cancellationService;

    public TripAdminService(
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            TripAssembler tripAssembler,
            TripCancellationService cancellationService
    ) {
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.telemetryRepo = telemetryRepo;
        this.tripAssembler = tripAssembler;
        this.cancellationService = cancellationService;
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<TripModels.TripSummaryView> listTrips(
            TripStatus status,
            OrderType orderType,
            Instant from,
            Instant to,
            String search,
            String cursor,
            Integer limit
    ) {
        CursorPage<TripJdbcRepository.SummaryRow> page =
                tripRepo.listAdminTrips(status, orderType, from, to, search, cursor, limit);
        List<TripModels.TripSummaryView> items = tripAssembler.toTripSummaryViews(page.items(), null);
        return new CursorPage<>(items, page.pageInfo());
    }

    @Override
    @Transactional(readOnly = true)
    public TripCoreAdminDetail getTripCoreDetail(UUID tripId) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripById(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        TripModels.TripView view = tripAssembler.toTripView(trip, stopRepo.findStopsByTripId(tripId), null);
        return new TripCoreAdminDetail(view, telemetryRepo.findEventsByTripId(tripId));
    }

    @Override
    public TripModels.TripView forceCancelTrip(UUID tripId, UUID staffId, String staffRole, String reason) {
        return cancellationService.forceCancelTrip(tripId, staffId, staffRole, reason);
    }
}
