package kg.tulpar.trip.application;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class TripReadService {

    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final TripAssembler tripAssembler;

    public TripReadService(
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            TripAssembler tripAssembler
    ) {
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.tripAssembler = tripAssembler;
    }

    @Transactional(readOnly = true)
    public Optional<TripModels.TripView> getActiveTrip(UUID userId) {
        return tripRepo.findActiveTripIdForUser(userId)
                .flatMap(id -> tripRepo.findTripById(id)
                        .map(t -> tripAssembler.toTripView(t, stopRepo.findStopsByTripId(id), userId)));
    }

    @Transactional(readOnly = true)
    public CursorPage<TripModels.TripSummaryView> listMyTrips(
            UUID userId, TripStatus status, String cursor, Integer limit
    ) {
        CursorPage<TripJdbcRepository.SummaryRow> page = tripRepo.listUserTrips(userId, status, cursor, limit);
        List<TripModels.TripSummaryView> mapped = tripAssembler.toTripSummaryViews(page.items(), userId);
        return new CursorPage<>(mapped, page.pageInfo());
    }

    @Transactional(readOnly = true)
    public TripModels.TripView getTripForParticipant(UUID tripId, UUID userId) {
        TripJdbcRepository.TripRow trip = tripRepo.findTripById(tripId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Trip not found."));
        if (!userId.equals(trip.commuterId()) && !userId.equals(trip.driverId())) {
            throw new TulparException(ErrorCode.FORBIDDEN, "You are not a participant of this trip.");
        }
        return tripAssembler.toTripView(trip, stopRepo.findStopsByTripId(tripId), userId);
    }
}
