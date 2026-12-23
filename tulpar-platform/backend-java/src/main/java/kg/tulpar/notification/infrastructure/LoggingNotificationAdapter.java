package kg.tulpar.notification.infrastructure;

import kg.tulpar.notification.domain.NotificationPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;

@Component
public class LoggingNotificationAdapter implements NotificationPort {

    private static final Logger log = LoggerFactory.getLogger(LoggingNotificationAdapter.class);

    @Override
    @Async
    public void notifyUser(UUID userId, String title, String body, Map<String, String> data) {
        log.info("Push notification dispatched: userId={}, title={}, keys={}",
                userId, title, data == null ? 0 : data.size());
    }
}
