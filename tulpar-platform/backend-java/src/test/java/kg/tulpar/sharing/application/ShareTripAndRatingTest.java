package kg.tulpar.sharing.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.PaymentMethod;
import kg.tulpar.common.domain.enums.TripStatus;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.domain.UserModerationPort;
import kg.tulpar.rating.application.RatingAndComplaintService;
import kg.tulpar.rating.infrastructure.persistence.RatingJdbcRepository;
import kg.tulpar.sharing.infrastructure.persistence.ShareTripJdbcRepository;
import kg.tulpar.trip.domain.TripModels;
import kg.tulpar.trip.domain.TripQueryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ShareTripAndRatingTest {

    private static final Instant NOW = Instant.parse("2026-12-18T14:50:00Z");

    @Mock
    private ShareTripJdbcRepository shareRepo;
    @Mock
    private RatingJdbcRepository ratingRepo;
    @Mock
    private TripQueryPort tripQueryPort;
    @Mock
    private UserModerationPort userModerationPort;
    @Mock
    private SimpMessagingTemplate messagingTemplate;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private ShareTripService shareTripService;
    private RatingAndComplaintService ratingService;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        TimeProvider tp = new TimeProvider() {
            @Override
            public Instant now() {
                return NOW;
            }

            @Override
            public Clock clock() {
                return clock;
            }
        };
        var props = new TulparProperties(
                "http://localhost:8000", "https://tulpar.kg/track",
                null, null, null);
        shareTripService = new ShareTripService(
                shareRepo, tripQueryPort, new ActiveShareTokenStore(props),
                new ShareTokenCipher(props), messagingTemplate, eventPublisher, tp);
        ratingService = new RatingAndComplaintService(ratingRepo, tripQueryPort, userModerationPort, tp);
    }

    @Test
    void publicTrackRedactsCoordinatesAndPolylineAfterCompletionAndRejectsRevoked() {
        UUID tripId = UUID.randomUUID();
        String activeToken = "tok-active";
        String revokedToken = "tok-revoked";

        when(shareRepo.findByRawToken(revokedToken)).thenReturn(Optional.of(
                new ShareTripJdbcRepository.ShareTokenRow(
                        UUID.randomUUID(), tripId, "h1", null, NOW.plusSeconds(3600), NOW.minusSeconds(10), NOW)));

        assertThatThrownBy(() -> shareTripService.getPublicTrack(revokedToken))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.SHARE_LINK_REVOKED_OR_EXPIRED);

        when(shareRepo.findByRawToken(activeToken)).thenReturn(Optional.of(
                new ShareTripJdbcRepository.ShareTokenRow(
                        UUID.randomUUID(), tripId, "h2", null, NOW.plusSeconds(3600), null, NOW)));

        // Completed trip MUST have null driverLocation, null routePolyline, null etaSeconds
        when(tripQueryPort.findPublicTrackSnapshot(tripId)).thenReturn(Optional.of(
                new TripQueryPort.PublicTrackSnapshot(
                        tripId, TripStatus.COMPLETED, "Azamat",
                        new TripModels.TripVehicleView("Toyota", "Camry", "White", "01KG 482 ABC", null),
                        "Asanbay", "Chuy 148",
                        new TripModels.TripLocationView(42.85, 74.61, 180.0, 20.0, NOW),
                        7840, 7840, 0, 100.0, "encoded_polyline", NOW)));

        var resp = shareTripService.getPublicTrack(activeToken);
        assertThat(resp.status()).isEqualTo(TripStatus.COMPLETED);
        assertThat(resp.driverFirstName()).isEqualTo("Azamat");
        assertThat(resp.driverLocation()).isNull();
        assertThat(resp.routePolyline()).isNull();
        assertThat(resp.etaSeconds()).isNull();
        assertThat(resp.progressPercent()).isEqualTo(100.0);
    }

    @Test
    void ratingsAllowCompletedTripsAndRejectDuplicateDirection() {
        UUID tripId = UUID.randomUUID();
        UUID commuterId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();

        when(tripQueryPort.findAuthorizationSnapshot(tripId)).thenReturn(Optional.of(
                new TripQueryPort.TripAuthorizationSnapshot(
                        tripId, commuterId, driverId, null, TripStatus.COMPLETED,
                        OrderType.SINGLE, CarClass.COMFORT, PaymentMethod.CASH, 27_500L, "KGS", 7840, 7840, 900,
                        NOW.minusSeconds(900), NOW)));

        var created = ratingService.submitRating(tripId, commuterId, 5, "Clean car");
        assertThat(created.score()).isEqualTo(5);
        verify(userModerationPort).addRating(driverId, 5);

        doThrow(new DataIntegrityViolationException("uq_trip_direction"))
                .when(ratingRepo).insertRating(any(), eq(tripId), eq(commuterId), eq(driverId),
                        eq("COMMUTER_TO_DRIVER"), anyInt(), any(), any());

        assertThatThrownBy(() -> ratingService.submitRating(tripId, commuterId, 4, "Second"))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.RATING_ALREADY_SUBMITTED);
    }
}
