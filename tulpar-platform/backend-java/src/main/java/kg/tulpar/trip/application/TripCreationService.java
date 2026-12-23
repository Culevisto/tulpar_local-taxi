package kg.tulpar.trip.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.StopStatus;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.common.infrastructure.persistence.IdempotencyJdbcStore;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.events.TripDomainEvents;
import kg.tulpar.trip.infrastructure.persistence.TripJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripStopJdbcRepository;
import kg.tulpar.trip.infrastructure.persistence.TripTelemetryJdbcRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class TripCreationService {

    private final TripJdbcRepository tripRepo;
    private final TripStopJdbcRepository stopRepo;
    private final TripTelemetryJdbcRepository telemetryRepo;
    private final IdempotencyJdbcStore idempotencyStore;
    private final PricingQuotePort pricingQuotePort;
    private final UserQueryPort userQueryPort;
    private final OrganizationQueryPort organizationQueryPort;
    private final EntryPointQueryPort entryPointPort;
    private final TripAssembler tripAssembler;
    private final ApplicationEventPublisher eventPublisher;
    private final TimeProvider timeProvider;

    public TripCreationService(
            TripJdbcRepository tripRepo,
            TripStopJdbcRepository stopRepo,
            TripTelemetryJdbcRepository telemetryRepo,
            IdempotencyJdbcStore idempotencyStore,
            PricingQuotePort pricingQuotePort,
            UserQueryPort userQueryPort,
            OrganizationQueryPort organizationQueryPort,
            EntryPointQueryPort entryPointPort,
            TripAssembler tripAssembler,
            ApplicationEventPublisher eventPublisher,
            TimeProvider timeProvider
    ) {
        this.tripRepo = tripRepo;
        this.stopRepo = stopRepo;
        this.telemetryRepo = telemetryRepo;
        this.idempotencyStore = idempotencyStore;
        this.pricingQuotePort = pricingQuotePort;
        this.userQueryPort = userQueryPort;
        this.organizationQueryPort = organizationQueryPort;
        this.entryPointPort = entryPointPort;
        this.tripAssembler = tripAssembler;
        this.eventPublisher = eventPublisher;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public TripModels.TripView createTrip(
            UUID commuterId,
            UUID quoteId,
            PaymentMethod paymentMethod,
            String comment,
            String rawIdempotencyKey
    ) {
        UUID idempotencyKey = IdempotencyJdbcStore.parseKey(rawIdempotencyKey);
        String cleanComment = (comment != null && !comment.isBlank()) ? comment.trim() : null;
        String requestHash = IdempotencyJdbcStore.sha256Hex(
                "CREATE:" + quoteId + ":" + paymentMethod.name() + ":" + (cleanComment == null ? "" : cleanComment)
        );

        Optional<IdempotencyJdbcStore.StoredRecord> existing =
                idempotencyStore.findExistingForUpdate(commuterId, idempotencyKey, requestHash);
        if (existing.isPresent()) {
            return idempotencyStore.deserialize(existing.get().responseBodyJson(), TripModels.TripView.class);
        }

        Instant now = timeProvider.now();
        PricingQuotePort.LockedQuoteSnapshot quote = pricingQuotePort.lockAndConsumeQuote(quoteId, commuterId, now);

        validateOrderBusinessRules(commuterId, quote, paymentMethod);

        UUID tripId = UUID.randomUUID();
        TripJdbcRepository.TripRow tripRow = new TripJdbcRepository.TripRow(
                tripId,
                quote.id(),
                commuterId,
                null,
                quote.organizationId(),
                TripStatus.SEARCHING_DRIVER,
                quote.orderType(),
                quote.carClass(),
                quote.womenOnly(),
                paymentMethod,
                quote.totalAmountMinorUnits(),
                quote.currency(),
                quote.distanceMeters(),
                0,
                quote.trafficDurationSeconds(),
                null,
                quote.trafficSource(),
                quote.routePolyline(),
                cleanComment,
                null,
                null,
                0L,
                now,
                null,
                null,
                null,
                null,
                null
        );

        try {
            tripRepo.insertTrip(tripRow);
        } catch (DataIntegrityViolationException ex) {
            throw new TulparException(
                    ErrorCode.ACTIVE_TRIP_ALREADY_EXISTS,
                    "Commuter already has an active ongoing trip."
            );
        }

        List<TripStopJdbcRepository.TripStopRow> stopRows = buildStopRows(tripId, quote.stops());
        stopRepo.insertStops(stopRows);
        telemetryRepo.insertEvent(
                tripId, "TRIP_CREATED", TripStatus.CREATED, TripStatus.SEARCHING_DRIVER,
                commuterId, "COMMUTER", null);

        TripModels.TripView view = tripAssembler.toTripView(tripRow, stopRows, commuterId);
        idempotencyStore.save(commuterId, idempotencyKey, requestHash, 201, view);

        eventPublisher.publishEvent(new TripDomainEvents.TripCreatedEvent(tripId));
        return view;
    }

    private void validateOrderBusinessRules(
            UUID commuterId,
            PricingQuotePort.LockedQuoteSnapshot quote,
            PaymentMethod paymentMethod
    ) {
        if (quote.womenOnly()) {
            var user = userQueryPort.findById(commuterId)
                    .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Commuter not found."));
            if (!user.isWomenOptionEligible()) {
                throw new TulparException(
                        ErrorCode.WOMEN_OPTION_NOT_ELIGIBLE,
                        "WOMEN safety option requires a female commuter account."
                );
            }
        }
        if (quote.orderType() == OrderType.B2B_BATCH) {
            if (paymentMethod != PaymentMethod.ORGANIZATION_INVOICE) {
                throw new TulparException(
                        ErrorCode.VALIDATION_ERROR,
                        "B2B_BATCH trips require paymentMethod ORGANIZATION_INVOICE."
                );
            }
            if (quote.organizationId() == null
                    || !organizationQueryPort.isActiveMember(commuterId, quote.organizationId())) {
                throw new TulparException(
                        ErrorCode.B2B_ORG_MEMBERSHIP_REQUIRED,
                        "Active B2B organization membership is required."
                );
            }
        } else if (paymentMethod == PaymentMethod.ORGANIZATION_INVOICE) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "ORGANIZATION_INVOICE payment is restricted to B2B_BATCH orders."
            );
        }
    }

    private List<TripStopJdbcRepository.TripStopRow> buildStopRows(
            UUID tripId,
            List<PricingQuotePort.QuoteStopSnapshot> quoteStops
    ) {
        Set<UUID> entryPointIds = quoteStops.stream()
                .map(PricingQuotePort.QuoteStopSnapshot::entryPointId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        Map<UUID, EntryPointQueryPort.EntryPointSnapshot> entryPoints = entryPointIds.isEmpty()
                ? Map.of()
                : entryPointPort.findActiveByIds(entryPointIds);

        List<TripStopJdbcRepository.TripStopRow> rows = new ArrayList<>(quoteStops.size());
        for (PricingQuotePort.QuoteStopSnapshot s : quoteStops) {
            String instructions = s.entryPointId() == null ? null : Optional.ofNullable(entryPoints.get(s.entryPointId()))
                    .map(EntryPointQueryPort.EntryPointSnapshot::driverInstructionsEn)
                    .orElse(null);
            rows.add(new TripStopJdbcRepository.TripStopRow(
                    UUID.randomUUID(),
                    tripId,
                    s.sequence(),
                    s.type(),
                    StopStatus.PENDING,
                    s.lat(),
                    s.lng(),
                    s.address(),
                    s.entryPointId(),
                    s.barrierCodeSnapshot(),
                    instructions,
                    null,
                    null,
                    null
            ));
        }
        return rows;
    }
}
