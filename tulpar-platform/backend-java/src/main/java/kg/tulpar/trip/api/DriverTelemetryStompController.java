package kg.tulpar.trip.api;

import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.trip.application.TelemetryIngestionService;
import kg.tulpar.trip.infrastructure.websocket.StompAuthChannelInterceptor;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;

import java.time.Instant;

@Controller
public class DriverTelemetryStompController {

    public record TelemetryFrame(
            double lat,
            double lng,
            Double heading,
            Double speedKmh,
            Double accuracyMeters,
            Instant recordedAt
    ) {
    }

    private final TelemetryIngestionService telemetryService;

    public DriverTelemetryStompController(TelemetryIngestionService telemetryService) {
        this.telemetryService = telemetryService;
    }

    @MessageMapping("/driver/telemetry")
    public void handleTelemetry(
            @Payload TelemetryFrame frame,
            StompAuthChannelInterceptor.StompUserPrincipal principal
    ) {
        if (principal == null || principal.isShareViewer() || principal.role() != UserRole.DRIVER) {
            return;
        }
        telemetryService.ingestTelemetry(
                principal.subjectId(),
                frame.lat(),
                frame.lng(),
                frame.heading(),
                frame.speedKmh(),
                frame.accuracyMeters(),
                frame.recordedAt()
        );
    }
}
