package kg.tulpar.analytics.application;

import kg.tulpar.analytics.domain.AnalyticsQueryPort;
import kg.tulpar.analytics.infrastructure.persistence.AnalyticsJdbcRepository;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.OutputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Service
public class AnalyticsService implements AnalyticsQueryPort {

    private static final long MAX_RANGE_DAYS = 366L;

    private final AnalyticsJdbcRepository repo;
    private final AnalyticsExportWriter exportWriter;
    private final TimeProvider timeProvider;

    public AnalyticsService(
            AnalyticsJdbcRepository repo,
            AnalyticsExportWriter exportWriter,
            TimeProvider timeProvider
    ) {
        this.repo = repo;
        this.exportWriter = exportWriter;
        this.timeProvider = timeProvider;
    }

    @Override
    @Transactional(readOnly = true)
    public SummaryView getSummary(Instant from, Instant to) {
        Instant[] range = resolveAndValidateRange(from, to);
        return repo.summarize(range[0], range[1]);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TimeseriesPoint> getTimeseries(Instant from, Instant to, Granularity granularity) {
        Instant[] range = resolveAndValidateRange(from, to);
        return repo.timeseries(range[0], range[1], granularity != null ? granularity : Granularity.DAY);
    }

    @Override
    @Transactional(readOnly = true)
    public void exportDataset(Dataset dataset, ExportFormat format, Instant from, Instant to, OutputStream out) {
        Instant[] range = resolveAndValidateRange(from, to);
        if (dataset == Dataset.TRIPS) {
            var rows = repo.fetchTripsForExport(range[0], range[1]);
            if (format == ExportFormat.PARQUET) {
                exportWriter.writeTripsParquet(rows, out);
            } else {
                exportWriter.writeTripsCsv(rows, out);
            }
        } else {
            var rows = repo.fetchTelemetryForExport(range[0], range[1]);
            if (format == ExportFormat.PARQUET) {
                exportWriter.writeTelemetryParquet(rows, out);
            } else {
                exportWriter.writeTelemetryCsv(rows, out);
            }
        }
    }

    private Instant[] resolveAndValidateRange(Instant from, Instant to) {
        Instant now = timeProvider.now();
        Instant effectiveTo = to != null ? to : now;
        Instant effectiveFrom = from != null ? from : effectiveTo.minus(30, ChronoUnit.DAYS);
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "'from' timestamp must not be after 'to'.");
        }
        if (Duration.between(effectiveFrom, effectiveTo).toDays() > MAX_RANGE_DAYS) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Date range must not exceed 366 days.");
        }
        return new Instant[]{effectiveFrom, effectiveTo};
    }
}
