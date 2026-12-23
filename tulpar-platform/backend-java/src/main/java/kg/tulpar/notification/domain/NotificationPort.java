package kg.tulpar.notification.domain;

import java.util.Map;
import java.util.UUID;

public interface NotificationPort {
    void notifyUser(UUID userId, String title, String body, Map<String, String> data);
}
