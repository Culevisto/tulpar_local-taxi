package kg.tulpar.admin.api;

import kg.tulpar.analytics.domain.AnalyticsQueryPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/analytics")
@PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
public class AdminAnalyticsController {

    private static final DateTimeFormatter MONTH_FMT =
            DateTimeFormatter.ofPattern("yyyy-MM").withZone(ZoneOffset.UTC);

    private final AnalyticsQueryPort analyticsPort;

    public AdminAnalyticsController(AnalyticsQueryPort analyticsPort) {
        this.analyticsPort = analyticsPort;
    }

    @GetMapping("/summary")
    public AnalyticsQueryPort.SummaryView summary(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        return analyticsPort.getSummary(from, to);
    }

    @GetMapping("/timeseries")
    public List<AnalyticsQueryPort.TimeseriesPoint> timeseries(
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(defaultValue = "DAY") AnalyticsQueryPort.Granularity granularity
    ) {
        return analyticsPort.getTimeseries(from, to, granularity);
    }

    @GetMapping("/export")
    public ResponseEntity<StreamingResponseBody> export(
            @RequestParam AnalyticsQueryPort.Dataset dataset,
            @RequestParam(defaultValue = "CSV") AnalyticsQueryPort.ExportFormat format,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to
    ) {
        String dateTag = MONTH_FMT.format(to != null ? to : Instant.now());
        String ext = format == AnalyticsQueryPort.ExportFormat.PARQUET ? "parquet" : "csv";
        String filename = "tulpar_" + dataset.name().toLowerCase() + "_" + dateTag + "." + ext;
        MediaType mediaType = format == AnalyticsQueryPort.ExportFormat.PARQUET
                ? MediaType.parseMediaType("application/vnd.apache.parquet")
                : MediaType.parseMediaType("text/csv; charset=utf-8");

        StreamingResponseBody body = out -> analyticsPort.exportDataset(dataset, format, from, to, out);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(mediaType)
                .body(body);
    }
}
