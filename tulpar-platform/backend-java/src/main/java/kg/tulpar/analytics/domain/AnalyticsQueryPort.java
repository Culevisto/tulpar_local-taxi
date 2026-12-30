package kg.tulpar.analytics.domain;

import java.io.OutputStream;
import java.time.Instant;
import java.util.List;

public interface AnalyticsQueryPort {

    enum Dataset {
        TRIPS,
        TELEMETRY
    }

    enum ExportFormat {
        CSV,
        PARQUET
    }

    enum Granularity {
        HOUR,
        DAY
    }

    record SummaryView(
            long totalTrips,
            long completedTrips,
            long cancelledTrips,
            long noDriverFoundTrips,
            double completionRatePercent,
            long grossMerchandiseValueMinorUnits,
            long platformCommissionMinorUnits,
            Double averageEtaErrorSeconds,
            long activeDriversOnlineNow,
            long activeTripsNow,
            String currency
    ) {
    }

    record TimeseriesPoint(
            Instant bucketStart,
            long tripsCompleted,
            long tripsCancelled,
            long revenueMinorUnits,
            double avgCongestionRatio,
            double avgEtaErrorSeconds
    ) {
    }

    SummaryView getSummary(Instant from, Instant to);

    List<TimeseriesPoint> getTimeseries(Instant from, Instant to, Granularity granularity);

    void exportDataset(Dataset dataset, ExportFormat format, Instant from, Instant to, OutputStream out);
}
