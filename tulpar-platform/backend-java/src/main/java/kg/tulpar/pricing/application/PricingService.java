package kg.tulpar.pricing.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.driver.domain.DriverDispatchQueryPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.pricing.domain.QuoteTtlProvider;
import kg.tulpar.pricing.infrastructure.persistence.PriceQuoteJdbcRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
public class PricingService {

    private static final int NEARBY_DRIVER_SEARCH_RADIUS_METERS = 5000;
    private static final int BASE_PICKUP_ETA_WITH_SUPPLY_S = 240;
    private static final int BASE_PICKUP_ETA_LOW_SUPPLY_S = 480;

    public record QuoteStopInput(
            int sequence,
            StopType type,
            double lat,
            double lng,
            String address,
            UUID entryPointId
    ) {
    }

    public record ClassQuoteView(
            UUID quoteId,
            CarClass carClass,
            int availableDriversNearby,
            int estimatedPickupSeconds,
            String currency,
            long totalAmountMinorUnits,
            PricingEngineClientPort.EngineBreakdown breakdown
    ) {
    }

    public record QuoteResponse(
            String pricingVersion,
            int distanceMeters,
            int freeFlowDurationSeconds,
            int trafficAdjustedDurationSeconds,
            double congestionRatio,
            CongestionLevel congestionLevel,
            TrafficSource trafficSource,
            String routePolyline,
            Instant expiresAt,
            List<ClassQuoteView> quotes
    ) {
    }

    private final PricingEngineClientPort engineClient;
    private final PriceQuoteJdbcRepository quoteRepository;
    private final QuoteTtlProvider quoteTtlProvider;
    private final UserQueryPort userQueryPort;
    private final OrganizationQueryPort organizationQueryPort;
    private final EntryPointQueryPort entryPointQueryPort;
    private final DriverDispatchQueryPort driverDispatchQueryPort;
    private final TimeProvider timeProvider;

    public PricingService(
            PricingEngineClientPort engineClient,
            PriceQuoteJdbcRepository quoteRepository,
            QuoteTtlProvider quoteTtlProvider,
            UserQueryPort userQueryPort,
            OrganizationQueryPort organizationQueryPort,
            EntryPointQueryPort entryPointQueryPort,
            DriverDispatchQueryPort driverDispatchQueryPort,
            TimeProvider timeProvider
    ) {
        this.engineClient = engineClient;
        this.quoteRepository = quoteRepository;
        this.quoteTtlProvider = quoteTtlProvider;
        this.userQueryPort = userQueryPort;
        this.organizationQueryPort = organizationQueryPort;
        this.entryPointQueryPort = entryPointQueryPort;
        this.driverDispatchQueryPort = driverDispatchQueryPort;
        this.timeProvider = timeProvider;
    }

    @Transactional
    public QuoteResponse createQuote(
            UUID commuterId,
            OrderType orderType,
            UUID organizationId,
            boolean womenOnly,
            CarClass requestedCarClass,
            List<QuoteStopInput> rawStops
    ) {
        UserQueryPort.UserSnapshot commuter = userQueryPort.findById(commuterId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Commuter account not found."));

        if (womenOnly && !commuter.isWomenOptionEligible()) {
            throw new TulparException(
                    ErrorCode.WOMEN_OPTION_NOT_ELIGIBLE,
                    "The WOMEN safety option is restricted to female-registered accounts."
            );
        }

        UUID resolvedOrgId = validateAndResolveOrganization(commuterId, orderType, organizationId);
        List<QuoteStopInput> orderedStops = validateAndSortStops(orderType, rawStops);
        List<PricingQuotePort.QuoteStopSnapshot> stopSnapshots = enrichStopsWithEntryPoints(orderedStops);

        List<CarClass> targetClasses = requestedCarClass != null
                ? List.of(requestedCarClass)
                : List.of(CarClass.ECONOMY, CarClass.COMFORT, CarClass.BUSINESS, CarClass.MINIVAN);

        Instant now = timeProvider.now();
        List<PricingEngineClientPort.EngineStop> engineStops = stopSnapshots.stream()
                .map(s -> new PricingEngineClientPort.EngineStop(s.lat(), s.lng()))
                .toList();

        PricingEngineClientPort.EngineCalculationResult calculation =
                engineClient.calculate(engineStops, targetClasses, orderType, now);

        Instant expiresAt = now.plusSeconds(Math.max(60, quoteTtlProvider.quoteTtlSeconds()));
        GeoPoint pickup = new GeoPoint(stopSnapshots.getFirst().lat(), stopSnapshots.getFirst().lng());

        List<PriceQuoteJdbcRepository.NewQuoteRecord> toInsert = new ArrayList<>();
        List<ClassQuoteView> views = new ArrayList<>();

        for (PricingEngineClientPort.EngineEstimate est : calculation.estimates()) {
            UUID quoteId = UUID.randomUUID();
            int nearby = driverDispatchQueryPort.countNearbyVerifiedOnlineDrivers(
                    pickup, est.carClass(), womenOnly, NEARBY_DRIVER_SEARCH_RADIUS_METERS);
            int pickupEtaSeconds = estimatePickupEta(nearby, calculation.congestionRatio());

            toInsert.add(new PriceQuoteJdbcRepository.NewQuoteRecord(
                    quoteId,
                    commuterId,
                    resolvedOrgId,
                    orderType,
                    est.carClass(),
                    womenOnly,
                    calculation,
                    est,
                    stopSnapshots,
                    expiresAt,
                    now
            ));
            views.add(new ClassQuoteView(
                    quoteId,
                    est.carClass(),
                    nearby,
                    pickupEtaSeconds,
                    Money.CURRENCY_KGS,
                    est.totalAmountMinorUnits(),
                    est.breakdown()
            ));
        }

        quoteRepository.insertQuotes(toInsert);

        return new QuoteResponse(
                calculation.pricingVersion(),
                calculation.distanceMeters(),
                calculation.freeFlowDurationSeconds(),
                calculation.trafficAdjustedDurationSeconds(),
                calculation.congestionRatio(),
                calculation.congestionLevel(),
                calculation.trafficSource(),
                calculation.routePolyline(),
                expiresAt,
                views
        );
    }

    private UUID validateAndResolveOrganization(UUID commuterId, OrderType orderType, UUID organizationId) {
        if (orderType == OrderType.B2B_BATCH) {
            if (organizationId == null || !organizationQueryPort.isActiveMember(commuterId, organizationId)) {
                throw new TulparException(
                        ErrorCode.B2B_ORG_MEMBERSHIP_REQUIRED,
                        "Active B2B organization membership is required for B2B_BATCH orders."
                );
            }
            return organizationId;
        }
        return null;
    }

    private List<QuoteStopInput> validateAndSortStops(OrderType orderType, List<QuoteStopInput> rawStops) {
        if (rawStops == null) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Stops are required.");
        }
        if (orderType == OrderType.SINGLE && rawStops.size() != 2) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "SINGLE orders require exactly 2 stops (PICKUP and DROPOFF).",
                    List.of(new FieldValidationError("stops", "INVALID_STOP_COUNT", "Exactly 2 stops required"))
            );
        }
        if (orderType == OrderType.B2B_BATCH && (rawStops.size() < 3 || rawStops.size() > 4)) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "B2B_BATCH orders require between 3 and 4 stops.",
                    List.of(new FieldValidationError("stops", "INVALID_STOP_COUNT", "3 to 4 stops required"))
            );
        }

        List<QuoteStopInput> sorted = rawStops.stream()
                .sorted(Comparator.comparingInt(QuoteStopInput::sequence))
                .toList();

        for (int i = 0; i < sorted.size(); i++) {
            QuoteStopInput stop = sorted.get(i);
            if (stop.sequence() != i) {
                throw new TulparException(
                        ErrorCode.VALIDATION_ERROR,
                        "Stop sequences must be contiguous starting from 0.",
                        List.of(new FieldValidationError("stops[" + i + "].sequence", "INVALID_SEQUENCE",
                                "Expected sequence " + i))
                );
            }
            new GeoPoint(stop.lat(), stop.lng()).requireWithinBishkek();
            if (i == 0 && stop.type() != StopType.PICKUP) {
                throw new TulparException(ErrorCode.VALIDATION_ERROR, "First stop must have type PICKUP.");
            }
            if (i == sorted.size() - 1 && stop.type() != StopType.DROPOFF) {
                throw new TulparException(ErrorCode.VALIDATION_ERROR, "Final stop must have type DROPOFF.");
            }
            if (i > 0 && i < sorted.size() - 1
                    && stop.type() != StopType.WAYPOINT_PICKUP
                    && stop.type() != StopType.WAYPOINT_DROPOFF) {
                throw new TulparException(
                        ErrorCode.VALIDATION_ERROR,
                        "Intermediate B2B stops must be WAYPOINT_PICKUP or WAYPOINT_DROPOFF."
                );
            }
        }
        return sorted;
    }

    private List<PricingQuotePort.QuoteStopSnapshot> enrichStopsWithEntryPoints(List<QuoteStopInput> stops) {
        List<PricingQuotePort.QuoteStopSnapshot> snapshots = new ArrayList<>(stops.size());
        for (QuoteStopInput s : stops) {
            String barrierSnapshot = null;
            if (s.entryPointId() != null) {
                EntryPointQueryPort.EntryPointSnapshot ep = entryPointQueryPort.findActiveById(s.entryPointId())
                        .orElseThrow(() -> new TulparException(
                                ErrorCode.RESOURCE_NOT_FOUND, "Referenced EntryPoint not found."));
                barrierSnapshot = ep.barrierCode();
            }
            snapshots.add(new PricingQuotePort.QuoteStopSnapshot(
                    s.sequence(), s.type(), s.lat(), s.lng(), s.address().trim(), s.entryPointId(), barrierSnapshot
            ));
        }
        return snapshots;
    }

    private int estimatePickupEta(int nearbyDrivers, double congestionRatio) {
        double safeRatio = Math.max(0.25, congestionRatio);
        int base = nearbyDrivers > 0 ? BASE_PICKUP_ETA_WITH_SUPPLY_S : BASE_PICKUP_ETA_LOW_SUPPLY_S;
        return (int) Math.round(base / Math.sqrt(safeRatio));
    }
}
