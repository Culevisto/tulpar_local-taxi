package kg.tulpar.pricing;

import kg.tulpar.AbstractPostgisIT;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.StopType;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import kg.tulpar.pricing.domain.PricingQuotePort;
import kg.tulpar.pricing.infrastructure.persistence.PriceQuoteJdbcRepository;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Tag("integration")
class PricingQuoteIT extends AbstractPostgisIT {

    @Autowired
    private PriceQuoteJdbcRepository quoteRepo;

    @Autowired
    private JdbcClient jdbcClient;

    @Test
    void persistsAndConsumesImmutableQuoteOnceOnly() {
        UUID commuterId = UUID.randomUUID();
        jdbcClient.sql("""
                INSERT INTO users (id, phone, role, first_name, last_name, gender, status, preferred_locale)
                VALUES (:id, '+996700778899', 'COMMUTER', 'Bermet', 'Sadykova', 'FEMALE', 'ACTIVE', 'en')
                """)
                .param("id", commuterId)
                .update();

        UUID quoteId = UUID.randomUUID();
        Instant now = Instant.now();
        var calc = new PricingEngineClientPort.EngineCalculationResult(
                "v1.2.0", 7840, 840, 1290, 0.65,
                CongestionLevel.MODERATE, TrafficSource.TOMTOM_LIVE, "poly", List.of());
        var est = new PricingEngineClientPort.EngineEstimate(
                CarClass.COMFORT, "KGS", 27500,
                new PricingEngineClientPort.EngineBreakdown(9500, 11500, 4000, 2500, 0));
        var stops = List.of(
                new PricingQuotePort.QuoteStopSnapshot(0, StopType.PICKUP, 42.81842, 74.62891, "Asanbay", null, "#11"),
                new PricingQuotePort.QuoteStopSnapshot(1, StopType.DROPOFF, 42.87592, 74.60371, "Chuy", null, null)
        );

        quoteRepo.insertQuotes(List.of(new PriceQuoteJdbcRepository.NewQuoteRecord(
                quoteId, commuterId, null, OrderType.SINGLE, CarClass.COMFORT, true,
                calc, est, stops, now.plusSeconds(300), now)));

        PricingQuotePort.LockedQuoteSnapshot locked = quoteRepo.lockAndConsumeQuote(quoteId, commuterId, now.plusSeconds(10));
        assertThat(locked.totalAmountMinorUnits()).isEqualTo(27500L);
        assertThat(locked.stops()).hasSize(2);

        // Consuming twice fails cleanly with QUOTE_EXPIRED
        assertThatThrownBy(() -> quoteRepo.lockAndConsumeQuote(quoteId, commuterId, now.plusSeconds(20)))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.QUOTE_EXPIRED);
    }
}
