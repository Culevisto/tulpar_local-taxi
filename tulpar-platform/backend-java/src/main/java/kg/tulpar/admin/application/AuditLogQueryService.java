package kg.tulpar.admin.application;

import jakarta.persistence.criteria.Predicate;
import kg.tulpar.admin.infrastructure.persistence.AuditLogEntity;
import kg.tulpar.admin.infrastructure.persistence.AuditLogJpaRepository;
import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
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
        Specification<AuditLogEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (actorId != null) {
                predicates.add(cb.equal(root.get("staffId"), actorId));
            }
            if (action != null && !action.isBlank()) {
                predicates.add(cb.equal(root.get("action"), action.trim()));
            }
            if (targetType != null && !targetType.isBlank()) {
                predicates.add(cb.equal(root.get("targetType"), targetType.trim()));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            if (token != null) {
                predicates.add(cb.or(
                        cb.lessThan(root.get("createdAt"), token.createdAt()),
                        cb.and(
                                cb.equal(root.get("createdAt"), token.createdAt()),
                                cb.lessThan(root.get("id"), token.id())
                        )
                ));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };

        PageRequest pageRequest = PageRequest.of(
                0,
                normalizedLimit + 1,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))
        );
        List<AuditLogEntity> rows = auditLogRepo.findAll(spec, pageRequest).getContent();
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
