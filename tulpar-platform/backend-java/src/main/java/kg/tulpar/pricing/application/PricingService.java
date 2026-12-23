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
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.pricing.domain.QuoteTtlProvider;
import kg.tulpar.pricing.infrastructure.persistence.PriceQuoteJdbcRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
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
    private final PricingLookupTxHelper lookupTxHelper;
    private final TimeProvider timeProvider;

    public PricingService(
            PricingEngineClientPort engineClient,
            PriceQuoteJdbcRepository quoteRepository,
            QuoteTtlProvider quoteTtlProvider,
            PricingLookupTxHelper lookupTxHelper,
            TimeProvider timeProvider
    ) {
        this.engineClient = engineClient;
        this.quoteRepository = quoteRepository;
        this.quoteTtlProvider = quoteTtlProvider;
        this.lookupTxHelper = lookupTxHelper;
        this.timeProvider = timeProvider;
    }

    public QuoteResponse createQuote(
            UUID commuterId,
            OrderType orderType,
            UUID organizationId,
            boolean womenOnly,
            CarClass requestedCarClass,
            List<QuoteStopInput> rawStops
    ) {
        List<QuoteStopInput> orderedStops = validateAndSortStops(orderType, rawStops);
        PricingLookupTxHelper.PreparedQuoteContext ctx = lookupTxHelper.prepareContext(
                commuterId, orderType, organizationId, womenOnly, orderedStops);
        UUID resolvedOrgId = ctx.resolvedOrganizationId();
        List<PricingQuotePort.QuoteStopSnapshot> stopSnapshots = ctx.stopSnapshots();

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
        Map<CarClass, Integer> nearbyByClass = ctx.nearbyDriversByClass();

        List<PriceQuoteJdbcRepository.NewQuoteRecord> toInsert = new ArrayList<>();
        List<ClassQuoteView> views = new ArrayList<>();

        for (PricingEngineClientPort.EngineEstimate est : calculation.estimates()) {
            UUID quoteId = UUID.randomUUID();
            int nearby = nearbyByClass.getOrDefault(est.carClass(), 0);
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

    private int estimatePickupEta(int nearbyDrivers, double congestionRatio) {
        double safeRatio = Math.max(0.25, congestionRatio);
        int base = nearbyDrivers > 0 ? BASE_PICKUP_ETA_WITH_SUPPLY_S : BASE_PICKUP_ETA_LOW_SUPPLY_S;
        return (int) Math.round(base / Math.sqrt(safeRatio));
    }
}
