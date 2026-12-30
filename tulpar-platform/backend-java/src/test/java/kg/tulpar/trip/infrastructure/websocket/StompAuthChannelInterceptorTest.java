package kg.tulpar.trip.infrastructure.websocket;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.SubjectStatusValidator;
import kg.tulpar.trip.domain.ShareTokenValidationPort;
import kg.tulpar.trip.domain.TripQueryPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StompAuthChannelInterceptorTest {

    @Mock
    private DriverAvailabilityPort driverAvailabilityPort;
    @Mock
    private ShareTokenValidationPort shareTokenPort;
    @Mock
    private TripQueryPort tripQueryPort;

    private JwtTokenService jwtTokenService;
    private StompAuthChannelInterceptor interceptor;
    private final MessageChannel dummyChannel = mock(MessageChannel.class);

    @BeforeEach
    void setUp() {
        var props = new TulparProperties(
                "http://localhost:8000",
                "https://tulpar.kg/track",
                new TulparProperties.SecurityProperties(
                        "stomp-test-jwt-secret-key-at-least-32-chars-long",
                        "", "", 900, 30, 15, "pepper", List.of(), List.of()),
                new TulparProperties.SmsProperties("logging"),
                new TulparProperties.GeoProperties("", "TulparTest")
        );
        jwtTokenService = new JwtTokenService(props, new SystemTimeProvider());
        interceptor = new StompAuthChannelInterceptor(
                jwtTokenService, List.of(), driverAvailabilityPort, shareTokenPort, tripQueryPort);
    }

    @Test
    void enforcesJwtAudienceAndParticipantAuthorizationOnConnectAndSubscribe() {
        UUID commuterId = UUID.randomUUID();
        UUID driverId = UUID.randomUUID();
        UUID tripId = UUID.randomUUID();

        // Missing headers -> UNAUTHORIZED
        assertThatThrownBy(() -> interceptor.preSend(connectFrame(null, null), dummyChannel))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.UNAUTHORIZED);

        // Wrong audience -> FORBIDDEN
        String crmJwt = jwtTokenService.issueAccessToken(UUID.randomUUID(), UserRole.MANAGER, JwtTokenService.AUDIENCE_CRM).token();
        assertThatThrownBy(() -> interceptor.preSend(connectFrame("Bearer " + crmJwt, null), dummyChannel))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.FORBIDDEN);

        // Valid commuter CONNECT
        String commuterJwt = jwtTokenService.issueAccessToken(commuterId, UserRole.COMMUTER, JwtTokenService.AUDIENCE_CLIENT).token();
        Message<?> connected = interceptor.preSend(connectFrame("Bearer " + commuterJwt, null), dummyChannel);
        var principal = (StompAuthChannelInterceptor.StompUserPrincipal) StompHeaderAccessor.wrap(connected).getUser();
        assertThat(principal).isNotNull();
        assertThat(principal.getName()).isEqualTo(commuterId.toString());

        // Commuter can subscribe to own trip, denied on non-participant trip or driver offers
        when(tripQueryPort.isParticipantInTrip(tripId, commuterId)).thenReturn(true);
        interceptor.preSend(subscribeFrame("/user/queue/trips/" + tripId, principal), dummyChannel);

        UUID otherTrip = UUID.randomUUID();
        when(tripQueryPort.isParticipantInTrip(otherTrip, commuterId)).thenReturn(false);
        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame("/user/queue/trips/" + otherTrip, principal), dummyChannel))
                .isInstanceOf(MessagingException.class);

        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame("/user/queue/driver/offers", principal), dummyChannel))
                .isInstanceOf(MessagingException.class);

        // Verified driver can SEND telemetry and subscribe to driver offers; unverified/suspended driver is denied
        when(driverAvailabilityPort.isVerifiedActive(driverId)).thenReturn(true);
        String driverJwt = jwtTokenService.issueAccessToken(driverId, UserRole.DRIVER, JwtTokenService.AUDIENCE_CLIENT).token();
        Message<?> driverConn = interceptor.preSend(connectFrame("Bearer " + driverJwt, null), dummyChannel);
        var driverPrincipal = (StompAuthChannelInterceptor.StompUserPrincipal) StompHeaderAccessor.wrap(driverConn).getUser();
        interceptor.preSend(subscribeFrame("/user/queue/driver/offers", driverPrincipal), dummyChannel);
        interceptor.preSend(sendFrame("/app/driver/telemetry", driverPrincipal), dummyChannel);

        when(driverAvailabilityPort.isVerifiedActive(driverId)).thenReturn(false);
        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame("/user/queue/driver/offers", driverPrincipal), dummyChannel))
                .isInstanceOf(MessagingException.class);
        assertThatThrownBy(() -> interceptor.preSend(sendFrame("/app/driver/telemetry", driverPrincipal), dummyChannel))
                .isInstanceOf(MessagingException.class);
    }

    @Test
    void publicShareViewerCanOnlySubscribeToMatchingShareTokenTopic() {
        UUID tripId = UUID.randomUUID();
        when(shareTokenPort.resolveActiveTripId("share_abc123")).thenReturn(Optional.of(tripId));

        Message<?> conn = interceptor.preSend(connectFrame(null, "share_abc123"), dummyChannel);
        var sharePrincipal = (StompAuthChannelInterceptor.StompUserPrincipal) StompHeaderAccessor.wrap(conn).getUser();
        assertThat(sharePrincipal.isShareViewer()).isTrue();

        interceptor.preSend(subscribeFrame("/topic/track/share_abc123", sharePrincipal), dummyChannel);

        // Blocked from subscribing to a different share token, private trip queue, or sending telemetry
        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame("/topic/track/other_token", sharePrincipal), dummyChannel))
                .isInstanceOf(MessagingException.class);
        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame("/user/queue/trips/" + tripId, sharePrincipal), dummyChannel))
                .isInstanceOf(MessagingException.class);
        assertThatThrownBy(() -> interceptor.preSend(sendFrame("/app/driver/telemetry", sharePrincipal), dummyChannel))
                .isInstanceOf(MessagingException.class);
    }

    private Message<byte[]> connectFrame(String auth, String shareToken) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        if (auth != null) {
            accessor.addNativeHeader("Authorization", auth);
        }
        if (shareToken != null) {
            accessor.addNativeHeader("X-Share-Token", shareToken);
        }
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private Message<byte[]> subscribeFrame(String dest, StompAuthChannelInterceptor.StompUserPrincipal principal) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        accessor.setDestination(dest);
        accessor.setUser(principal);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private Message<byte[]> sendFrame(String dest, StompAuthChannelInterceptor.StompUserPrincipal principal) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination(dest);
        accessor.setUser(principal);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
