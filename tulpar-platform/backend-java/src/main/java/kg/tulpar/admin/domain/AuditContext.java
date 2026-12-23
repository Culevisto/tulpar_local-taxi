package kg.tulpar.admin.domain;

import java.util.UUID;

/**
 * Allows audited admin service methods to attach explicit targetId, reason, and JSON metadata
 * for AuditLogAspect within the current request thread.
 */
public final class AuditContext {

    public record AuditDetail(UUID targetId, String reason, String metadataJson) {
    }

    private static final ThreadLocal<AuditDetail> CURRENT = new ThreadLocal<>();

    private AuditContext() {
    }

    public static void set(UUID targetId, String reason, String metadataJson) {
        CURRENT.set(new AuditDetail(targetId, reason, metadataJson));
    }

    public static AuditDetail getAndClear() {
        AuditDetail detail = CURRENT.get();
        CURRENT.remove();
        return detail;
    }

    public static void clear() {
        CURRENT.remove();
    }
}
