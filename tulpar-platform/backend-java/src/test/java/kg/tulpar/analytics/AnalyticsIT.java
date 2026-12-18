package kg.tulpar.analytics;

import kg.tulpar.AbstractPostgisIT;
import kg.tulpar.analytics.domain.AnalyticsQueryPort;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Tag("integration")
class AnalyticsIT extends AbstractPostgisIT {

    @Autowired
    private AnalyticsQueryPort analyticsPort;

    @Test
    void queriesAnalyticsViewsAndProducesParquetBytes() {
        Instant to = Instant.now().plus(1, ChronoUnit.DAYS);
        Instant from = to.minus(30, ChronoUnit.DAYS);

        var summary = analyticsPort.getSummary(from, to);
        assertThat(summary.currency()).isEqualTo("KGS");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        analyticsPort.exportDataset(AnalyticsQueryPort.Dataset.TRIPS, AnalyticsQueryPort.ExportFormat.PARQUET, from, to, out);
        byte[] bytes = out.toByteArray();
        assertThat(new String(bytes, 0, 4, StandardCharsets.US_ASCII)).isEqualTo("PAR1");
    }
}
