package kg.tulpar.pricing.infrastructure.persistence;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.Money;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class PriceQuoteJdbcRepository implements PricingQuotePort {

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public PriceQuoteJdbcRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    public record NewQuoteRecord(
            UUID quoteId,
            UUID commuterId,
            UUID organizationId,
            OrderType orderType,
            CarClass carClass,
            boolean womenOnly,
            PricingEngineClientPort.EngineCalculationResult calculation,
            PricingEngineClientPort.EngineEstimate estimate,
            List<QuoteStopSnapshot> stopsSnapshot,
            Instant expiresAt,
            Instant createdAt
    ) {
    }

    @Transactional
    public void insertQuotes(List<NewQuoteRecord> records) {
        for (NewQuoteRecord rec : records) {
            jdbcClient.sql("""
                    INSERT INTO price_quotes (
                        id, commuter_id, organization_id, order_type, car_class, women_only,
                        pricing_version, traffic_source, congestion_level, congestion_ratio,
                        distance_meters, free_flow_duration_s, traffic_duration_s, route_polyline,
                        total_amount_minor, breakdown_json, stops_snapshot_json, expires_at, created_at
                    ) VALUES (
                        :id, :commuterId, :orgId, :orderType, :carClass, :womenOnly,
                        :pricingVersion, :trafficSource, :congestionLevel, :congestionRatio,
                        :distanceMeters, :freeFlowDurationS, :trafficDurationS, :routePolyline,
                        :totalAmountMinor, CAST(:breakdownJson AS jsonb), CAST(:stopsJson AS jsonb),
                        :expiresAt, :createdAt
                    )
                    """)
                    .param("id", rec.quoteId())
                    .param("commuterId", rec.commuterId())
                    .param("orgId", rec.organizationId())
                    .param("orderType", rec.orderType().name())
                    .param("carClass", rec.carClass().name())
                    .param("womenOnly", rec.womenOnly())
                    .param("pricingVersion", rec.calculation().pricingVersion())
                    .param("trafficSource", rec.calculation().trafficSource().name())
                    .param("congestionLevel", rec.calculation().congestionLevel().name())
                    .param("congestionRatio", rec.calculation().congestionRatio())
                    .param("distanceMeters", rec.calculation().distanceMeters())
                    .param("freeFlowDurationS", rec.calculation().freeFlowDurationSeconds())
                    .param("trafficDurationS", rec.calculation().trafficAdjustedDurationSeconds())
                    .param("routePolyline", rec.calculation().routePolyline())
                    .param("totalAmountMinor", rec.estimate().totalAmountMinorUnits())
                    .param("breakdownJson", toJson(rec.estimate().breakdown()))
                    .param("stopsJson", toJson(rec.stopsSnapshot()))
                    .param("expiresAt", Timestamp.from(rec.expiresAt()))
                    .param("createdAt", Timestamp.from(rec.createdAt()))
                    .update();
        }
    }

    @Override
    @Transactional
    public LockedQuoteSnapshot lockAndConsumeQuote(UUID quoteId, UUID commuterId, Instant now) {
        LockedQuoteSnapshot locked = jdbcClient.sql("""
                SELECT id, commuter_id, organization_id, order_type, car_class, women_only,
                       pricing_version, traffic_source, congestion_level, congestion_ratio,
                       distance_meters, free_flow_duration_s, traffic_duration_s, route_polyline,
                       total_amount_minor, stops_snapshot_json, expires_at, consumed_at
                FROM price_quotes
                WHERE id = :id AND commuter_id = :commuterId
                FOR UPDATE
                """)
                .param("id", quoteId)
                .param("commuterId", commuterId)
                .query((rs, rowNum) -> {
                    Timestamp consumedTs = rs.getTimestamp("consumed_at");
                    return new LockedQuoteSnapshot(
                            rs.getObject("id", UUID.class),
                            rs.getObject("commuter_id", UUID.class),
                            rs.getObject("organization_id", UUID.class),
                            OrderType.valueOf(rs.getString("order_type")),
                            CarClass.valueOf(rs.getString("car_class")),
                            rs.getBoolean("women_only"),
                            rs.getString("pricing_version"),
                            TrafficSource.valueOf(rs.getString("traffic_source")),
                            CongestionLevel.valueOf(rs.getString("congestion_level")),
                            rs.getDouble("congestion_ratio"),
                            rs.getInt("distance_meters"),
                            rs.getInt("free_flow_duration_s"),
                            rs.getInt("traffic_duration_s"),
                            rs.getString("route_polyline"),
                            rs.getLong("total_amount_minor"),
                            Money.CURRENCY_KGS,
                            fromJsonStops(rs.getString("stops_snapshot_json")),
                            rs.getTimestamp("expires_at").toInstant(),
                            consumedTs != null ? consumedTs.toInstant() : null
                    );
                })
                .optional()
                .orElseThrow(() -> new TulparException(
                        ErrorCode.RESOURCE_NOT_FOUND, "Price quote not found."));

        if (locked.consumedAt() != null || !locked.expiresAt().isAfter(now)) {
            throw new TulparException(
                    ErrorCode.QUOTE_EXPIRED,
                    "Price quote has expired or has already been used."
            );
        }

        jdbcClient.sql("UPDATE price_quotes SET consumed_at = :now WHERE id = :id")
                .param("now", Timestamp.from(now))
                .param("id", quoteId)
                .update();

        return new LockedQuoteSnapshot(
                locked.id(), locked.commuterId(), locked.organizationId(),
                locked.orderType(), locked.carClass(), locked.womenOnly(),
                locked.pricingVersion(), locked.trafficSource(), locked.congestionLevel(),
                locked.congestionRatio(), locked.distanceMeters(),
                locked.freeFlowDurationSeconds(), locked.trafficDurationSeconds(),
                locked.routePolyline(), locked.totalAmountMinorUnits(), locked.currency(),
                locked.stops(), locked.expiresAt(), now
        );
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PricingEngineClientPort.EngineBreakdown> findBreakdownByQuoteId(UUID quoteId) {
        if (quoteId == null) {
            return Optional.empty();
        }
        return jdbcClient.sql("SELECT breakdown_json FROM price_quotes WHERE id = :id")
                .param("id", quoteId)
                .query(String.class)
                .optional()
                .map(this::fromJsonBreakdown);
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize quote JSON", ex);
        }
    }

    private PricingEngineClientPort.EngineBreakdown fromJsonBreakdown(String raw) {
        try {
            return objectMapper.readValue(raw, PricingEngineClientPort.EngineBreakdown.class);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse breakdown_json", ex);
        }
    }

    private List<QuoteStopSnapshot> fromJsonStops(String raw) {
        try {
            return objectMapper.readValue(raw, new TypeReference<>() {
            });
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to parse stops_snapshot_json", ex);
        }
    }
}
