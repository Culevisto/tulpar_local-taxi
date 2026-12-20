package kg.tulpar.admin.application;

import kg.tulpar.admin.infrastructure.persistence.AuditLogEntity;
import kg.tulpar.admin.infrastructure.persistence.AuditLogJpaRepository;
import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class AuditLogQueryService {

    public record AuditLogView(
            UUID id,
            UUID staffId,
            String action,
            String targetType,
            UUID targetId,
            String reason,
            String metadata,
            UUID requestId,
            Instant createdAt
    ) {
    }

    private final AuditLogJpaRepository auditLogRepo;

    public AuditLogQueryService(AuditLogJpaRepository auditLogRepo) {
        this.auditLogRepo = auditLogRepo;
    }

    @Transactional(readOnly = true)
    public CursorPage<AuditLogView> listAuditLogs(
            UUID actorId,
            String action,
            String targetType,
            Instant from,
            Instant to,
            String cursor,
            Integer limit
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        List<AuditLogEntity> rows = auditLogRepo.findWithFilters(
                actorId,
                action,
                targetType,
                from,
                to,
                token != null ? token.createdAt() : null,
                token != null ? token.id() : null,
                PageRequest.of(0, normalizedLimit + 1)
        );
        return CursorPage.of(
                rows.stream().map(a -> new AuditLogView(
                        a.getId(), a.getStaffId(), a.getAction(), a.getTargetType(),
                        a.getTargetId(), a.getReason(), a.getMetadata(), a.getRequestId(), a.getCreatedAt()
                )).toList(),
                normalizedLimit,
                row -> new CursorCodec.CursorToken(row.createdAt(), row.id())
        );
    }
}
