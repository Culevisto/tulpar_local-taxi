package kg.tulpar.trip.infrastructure.websocket;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import kg.tulpar.common.infrastructure.TulparProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

    private static final long HEARTBEAT_INTERVAL_MS = 10_000L;

    private final StompAuthChannelInterceptor authChannelInterceptor;
    private final TulparProperties properties;
    private final Set<String> activeSessions = ConcurrentHashMap.newKeySet();

    public WebSocketConfig(
            StompAuthChannelInterceptor authChannelInterceptor,
            TulparProperties properties,
            MeterRegistry meterRegistry
    ) {
        this.authChannelInterceptor = authChannelInterceptor;
        this.properties = properties;
        Gauge.builder("tulpar.stomp.active.sessions", activeSessions, Set::size)
                .description("Currently connected authenticated STOMP WebSocket sessions")
                .register(meterRegistry);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("tulpar-stomp-hb-");
        scheduler.initialize();

        registry.enableSimpleBroker("/topic", "/queue")
                .setHeartbeatValue(new long[]{HEARTBEAT_INTERVAL_MS, HEARTBEAT_INTERVAL_MS})
                .setTaskScheduler(scheduler);
        registry.setApplicationDestinationPrefixes("/app");
        registry.setUserDestinationPrefix("/user");
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        List<String> origins = new ArrayList<>();
        if (properties.security() != null && properties.security().clientCorsOrigins() != null) {
            origins.addAll(properties.security().clientCorsOrigins());
        }
        if (properties.security() != null && properties.security().crmCorsOrigins() != null) {
            origins.addAll(properties.security().crmCorsOrigins());
        }
        if (origins.isEmpty()) {
            registry.addEndpoint("/ws");
            return;
        }
        registry.addEndpoint("/ws")
                .setAllowedOriginPatterns(origins.toArray(String[]::new));
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authChannelInterceptor);
    }

    @EventListener
    public void onConnect(SessionConnectedEvent event) {
        Object sid = event.getMessage().getHeaders().get("simpSessionId");
        if (sid != null) {
            activeSessions.add(sid.toString());
        }
    }

    @EventListener
    public void onDisconnect(SessionDisconnectEvent event) {
        activeSessions.remove(event.getSessionId());
    }
}
