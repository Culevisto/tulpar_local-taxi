package kg.tulpar.trip.infrastructure.websocket;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.driver.domain.DriverAvailabilityPort;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.identity.infrastructure.security.SubjectStatusValidator;
import kg.tulpar.trip.domain.ShareTokenValidationPort;
import kg.tulpar.trip.domain.TripQueryPort;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

import java.security.Principal;
import java.util.List;
import java.util.UUID;

@Component
public class StompAuthChannelInterceptor implements ChannelInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String HEADER_SHARE_TOKEN = "X-Share-Token";
    private static final String USER_TRIPS_PREFIX = "/user/queue/trips/";
    private static final String TOPIC_TRACK_PREFIX = "/topic/track/";
    private static final String USER_DRIVER_OFFERS = "/user/queue/driver/offers";
    private static final String APP_DRIVER_TELEMETRY = "/app/driver/telemetry";

    public record StompUserPrincipal(
            UUID subjectId,
            UserRole role,
            String rawShareToken,
            UUID shareTripId
    ) implements Principal {

        public boolean isShareViewer() {
            return rawShareToken != null;
        }

        @Override
        public String getName() {
            return subjectId != null ? subjectId.toString() : "share:" + rawShareToken;
        }
    }

    private final JwtTokenService jwtTokenService;
    private final List<SubjectStatusValidator> statusValidators;
    private final DriverAvailabilityPort driverAvailabilityPort;
    private final ShareTokenValidationPort shareTokenPort;
    private final TripQueryPort tripQueryPort;

    public StompAuthChannelInterceptor(
            JwtTokenService jwtTokenService,
            List<SubjectStatusValidator> statusValidators,
            DriverAvailabilityPort driverAvailabilityPort,
            ShareTokenValidationPort shareTokenPort,
            TripQueryPort tripQueryPort
    ) {
        this.jwtTokenService = jwtTokenService;
        this.statusValidators = statusValidators;
        this.driverAvailabilityPort = driverAvailabilityPort;
        this.shareTokenPort = shareTokenPort;
        this.tripQueryPort = tripQueryPort;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        StompCommand command = accessor.getCommand();
        if (StompCommand.CONNECT.equals(command)) {
            StompUserPrincipal principal = authenticateConnect(accessor);
            if (!accessor.isMutable()) {
                StompHeaderAccessor copy = StompHeaderAccessor.wrap(message);
                copy.setUser(principal);
                copy.setLeaveMutable(true);
                return MessageBuilder.createMessage(message.getPayload(), copy.getMessageHeaders());
            }
            accessor.setUser(principal);
            return message;
        }

        Principal rawPrincipal = accessor.getUser();
        if (!(rawPrincipal instanceof StompUserPrincipal principal)) {
            throw new MessagingException(message, "Unauthenticated STOMP frame.");
        }

        if (StompCommand.SUBSCRIBE.equals(command)) {
            authorizeSubscribe(accessor.getDestination(), principal, message);
        } else if (StompCommand.SEND.equals(command)) {
            authorizeSend(accessor.getDestination(), principal, message);
        }
        return message;
    }

    private StompUserPrincipal authenticateConnect(StompHeaderAccessor accessor) {
        String authHeader = accessor.getFirstNativeHeader("Authorization");
        if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
            String rawJwt = authHeader.substring(BEARER_PREFIX.length()).trim();
            AuthenticatedPrincipal user = jwtTokenService.parseAndValidate(rawJwt, JwtTokenService.AUDIENCE_CLIENT);
            validateSubjectStatus(user.subjectId(), user.role());
            return new StompUserPrincipal(user.subjectId(), user.role(), null, null);
        }

        String shareToken = accessor.getFirstNativeHeader(HEADER_SHARE_TOKEN);
        if (shareToken != null && !shareToken.isBlank()) {
            UUID tripId = shareTokenPort.resolveActiveTripId(shareToken.trim())
                    .orElseThrow(() -> new TulparException(
                            ErrorCode.SHARE_LINK_REVOKED_OR_EXPIRED,
                            "Share link is invalid, expired, or revoked."
                    ));
            return new StompUserPrincipal(null, null, shareToken.trim(), tripId);
        }

        throw new TulparException(ErrorCode.UNAUTHORIZED, "STOMP CONNECT requires Bearer JWT or X-Share-Token.");
    }

    private void authorizeSubscribe(String destination, StompUserPrincipal principal, Message<?> message) {
        if (destination == null) {
            throw new MessagingException(message, "Missing STOMP subscription destination.");
        }
        if (USER_DRIVER_OFFERS.equals(destination)) {
            requireVerifiedActiveDriver(principal, message,
                    "Only verified DRIVER connections may subscribe to driver offers.");
            return;
        }
        if (destination.startsWith(USER_TRIPS_PREFIX)) {
            if (principal.isShareViewer()) {
                throw new MessagingException(message, "Share viewers cannot subscribe to private trip updates.");
            }
            requireActiveAccount(principal, message);
            UUID tripId = parseUuidSuffix(destination.substring(USER_TRIPS_PREFIX.length()), message);
            if (!tripQueryPort.isParticipantInTrip(tripId, principal.subjectId())) {
                throw new MessagingException(message, "Access denied to trip stream.");
            }
            return;
        }
        if (destination.startsWith(TOPIC_TRACK_PREFIX)) {
            String token = destination.substring(TOPIC_TRACK_PREFIX.length());
            if (!principal.isShareViewer()
                    || !principal.rawShareToken().equals(token)
                    || shareTokenPort.resolveActiveTripId(token).isEmpty()) {
                throw new MessagingException(message, "Invalid or unauthorized public tracking subscription.");
            }
            return;
        }
        throw new MessagingException(message, "Subscription destination not allowed: " + destination);
    }

    private void authorizeSend(String destination, StompUserPrincipal principal, Message<?> message) {
        if (APP_DRIVER_TELEMETRY.equals(destination)) {
            requireVerifiedActiveDriver(principal, message, "Only verified DRIVER connections may send telemetry.");
            return;
        }
        throw new MessagingException(message, "STOMP SEND destination not allowed: " + destination);
    }

    private void validateSubjectStatus(UUID subjectId, UserRole role) {
        for (SubjectStatusValidator v : statusValidators) {
            if (v.supports(JwtTokenService.AUDIENCE_CLIENT)) {
                v.validateActive(subjectId, role);
            }
        }
    }

    private void requireActiveAccount(StompUserPrincipal principal, Message<?> message) {
        try {
            validateSubjectStatus(principal.subjectId(), principal.role());
        } catch (RuntimeException ex) {
            throw new MessagingException(message, ex.getMessage(), ex);
        }
    }

    private void requireVerifiedActiveDriver(StompUserPrincipal principal, Message<?> message, String deniedMessage) {
        if (principal.isShareViewer() || principal.role() != UserRole.DRIVER) {
            throw new MessagingException(message, deniedMessage);
        }
        requireActiveAccount(principal, message);
        if (!driverAvailabilityPort.isVerifiedActive(principal.subjectId())) {
            throw new MessagingException(message, deniedMessage);
        }
    }

    private UUID parseUuidSuffix(String raw, Message<?> message) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            throw new MessagingException(message, "Invalid trip ID in destination.");
        }
    }
}
