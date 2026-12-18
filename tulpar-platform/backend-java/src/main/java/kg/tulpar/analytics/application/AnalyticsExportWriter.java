package kg.tulpar.analytics.application;

import kg.tulpar.analytics.infrastructure.persistence.AnalyticsJdbcRepository;
import org.apache.avro.Schema;
import org.apache.avro.SchemaBuilder;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericRecord;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.parquet.avro.AvroParquetWriter;
import org.apache.parquet.conf.PlainParquetConfiguration;
import org.apache.parquet.hadoop.ParquetFileWriter;
import org.apache.parquet.hadoop.ParquetWriter;
import org.apache.parquet.hadoop.metadata.CompressionCodecName;
import org.apache.parquet.io.OutputFile;
import org.apache.parquet.io.PositionOutputStream;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;

@Component
public class AnalyticsExportWriter {

    private static final Schema TRIP_AVRO_SCHEMA = SchemaBuilder.record("TulparTripTrainingRow")
            .namespace("kg.tulpar.analytics")
            .fields()
            .requiredString("tripId")
            .requiredString("orderType")
            .requiredString("carClass")
            .requiredInt("stopsCount")
            .requiredDouble("pickupLat")
            .requiredDouble("pickupLng")
            .requiredDouble("dropoffLat")
            .requiredDouble("dropoffLng")
            .requiredInt("plannedDistanceMeters")
            .requiredInt("coveredDistanceMeters")
            .requiredInt("plannedEtaSeconds")
            .requiredInt("actualDurationSeconds")
            .requiredDouble("congestionRatio")
            .requiredString("congestionLevel")
            .requiredString("trafficSource")
            .requiredInt("hourOfDayBishkek")
            .requiredInt("dayOfWeekBishkek")
            .requiredString("createdAt")
            .requiredString("completedAt")
            .endRecord();

    private static final Schema TELEMETRY_AVRO_SCHEMA = SchemaBuilder.record("TulparTelemetryRow")
            .namespace("kg.tulpar.analytics")
            .fields()
            .requiredLong("id")
            .requiredString("tripId")
            .requiredDouble("lat")
            .requiredDouble("lng")
            .optionalDouble("heading")
            .optionalDouble("speedKmh")
            .optionalDouble("accuracyMeters")
            .requiredString("recordedAt")
            .endRecord();

    public void writeTripsCsv(List<AnalyticsJdbcRepository.TripAnalyticsExportRow> rows, OutputStream out) {
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader(
                        "trip_id", "order_type", "car_class", "stops_count",
                        "pickup_lat", "pickup_lng", "dropoff_lat", "dropoff_lng",
                        "planned_distance_meters", "covered_distance_meters",
                        "planned_eta_seconds", "actual_duration_seconds",
                        "congestion_ratio", "congestion_level", "traffic_source",
                        "hour_of_day_bishkek", "day_of_week_bishkek", "created_at", "completed_at"
                )
                .build();
        try (CSVPrinter printer = new CSVPrinter(new OutputStreamWriter(out, StandardCharsets.UTF_8), format)) {
            for (var r : rows) {
                printer.printRecord(
                        r.tripId(), r.orderType(), r.carClass(), r.stopsCount(),
                        r.pickupLat(), r.pickupLng(), r.dropoffLat(), r.dropoffLng(),
                        r.plannedDistanceMeters(), r.coveredDistanceMeters(),
                        r.plannedEtaSeconds(), r.actualDurationSeconds(),
                        r.congestionRatio(), r.congestionLevel(), r.trafficSource(),
                        r.hourOfDayBishkek(), r.dayOfWeekBishkek(), r.createdAt(), r.completedAt()
                );
            }
            printer.flush();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write CSV trips export", ex);
        }
    }

    public void writeTelemetryCsv(List<AnalyticsJdbcRepository.TelemetryExportRow> rows, OutputStream out) {
        CSVFormat format = CSVFormat.DEFAULT.builder()
                .setHeader("id", "trip_id", "lat", "lng", "heading", "speed_kmh", "accuracy_meters", "recorded_at")
                .build();
        try (CSVPrinter printer = new CSVPrinter(new OutputStreamWriter(out, StandardCharsets.UTF_8), format)) {
            for (var r : rows) {
                printer.printRecord(
                        r.id(), r.tripId(), r.lat(), r.lng(),
                        r.heading(), r.speedKmh(), r.accuracyMeters(), r.recordedAt()
                );
            }
            printer.flush();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write CSV telemetry export", ex);
        }
    }

    public void writeTripsParquet(List<AnalyticsJdbcRepository.TripAnalyticsExportRow> rows, OutputStream out) {
        try (ParquetWriter<GenericRecord> writer = buildParquetWriter(TRIP_AVRO_SCHEMA, out)) {
            for (var r : rows) {
                GenericRecord rec = new GenericData.Record(TRIP_AVRO_SCHEMA);
                rec.put("tripId", r.tripId().toString());
                rec.put("orderType", r.orderType());
                rec.put("carClass", r.carClass());
                rec.put("stopsCount", r.stopsCount());
                rec.put("pickupLat", r.pickupLat());
                rec.put("pickupLng", r.pickupLng());
                rec.put("dropoffLat", r.dropoffLat());
                rec.put("dropoffLng", r.dropoffLng());
                rec.put("plannedDistanceMeters", r.plannedDistanceMeters());
                rec.put("coveredDistanceMeters", r.coveredDistanceMeters());
                rec.put("plannedEtaSeconds", r.plannedEtaSeconds());
                rec.put("actualDurationSeconds", r.actualDurationSeconds());
                rec.put("congestionRatio", r.congestionRatio());
                rec.put("congestionLevel", r.congestionLevel());
                rec.put("trafficSource", r.trafficSource());
                rec.put("hourOfDayBishkek", r.hourOfDayBishkek());
                rec.put("dayOfWeekBishkek", r.dayOfWeekBishkek());
                rec.put("createdAt", r.createdAt().toString());
                rec.put("completedAt", r.completedAt().toString());
                writer.write(rec);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write Parquet trips export", ex);
        }
    }

    public void writeTelemetryParquet(List<AnalyticsJdbcRepository.TelemetryExportRow> rows, OutputStream out) {
        try (ParquetWriter<GenericRecord> writer = buildParquetWriter(TELEMETRY_AVRO_SCHEMA, out)) {
            for (var r : rows) {
                GenericRecord rec = new GenericData.Record(TELEMETRY_AVRO_SCHEMA);
                rec.put("id", r.id());
                rec.put("tripId", r.tripId().toString());
                rec.put("lat", r.lat());
                rec.put("lng", r.lng());
                rec.put("heading", r.heading());
                rec.put("speedKmh", r.speedKmh());
                rec.put("accuracyMeters", r.accuracyMeters());
                rec.put("recordedAt", r.recordedAt().toString());
                writer.write(rec);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write Parquet telemetry export", ex);
        }
    }

    private ParquetWriter<GenericRecord> buildParquetWriter(Schema schema, OutputStream target) throws IOException {
        OutputFile outputFile = new StreamingOutputFile(target);
        return AvroParquetWriter.<GenericRecord>builder(outputFile)
                .withConf(new PlainParquetConfiguration())
                .withSchema(schema)
                .withWriteMode(ParquetFileWriter.Mode.OVERWRITE)
                .withCompressionCodec(CompressionCodecName.UNCOMPRESSED)
                .build();
    }

    private static final class StreamingOutputFile implements OutputFile {

        private final OutputStream out;

        private StreamingOutputFile(OutputStream out) {
            this.out = out;
        }

        @Override
        public PositionOutputStream create(long blockSizeHint) {
            return createOrOverwrite(blockSizeHint);
        }

        @Override
        public PositionOutputStream createOrOverwrite(long blockSizeHint) {
            return new CountingPositionOutputStream(out);
        }

        @Override
        public boolean supportsBlockSize() {
            return false;
        }

        @Override
        public long defaultBlockSize() {
            return 0;
        }
    }

    private static final class CountingPositionOutputStream extends PositionOutputStream {

        private final OutputStream delegate;
        private long pos;

        private CountingPositionOutputStream(OutputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public long getPos() {
            return pos;
        }

        @Override
        public void write(int b) throws IOException {
            delegate.write(b);
            pos++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            delegate.write(b, off, len);
            pos += len;
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() throws IOException {
            delegate.flush();
        }
    }
}
