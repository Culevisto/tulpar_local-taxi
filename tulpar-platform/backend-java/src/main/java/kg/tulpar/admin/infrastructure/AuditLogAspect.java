package kg.tulpar.admin.infrastructure;

import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.admin.infrastructure.persistence.AuditLogEntity;
import kg.tulpar.admin.infrastructure.persistence.AuditLogJpaRepository;
import kg.tulpar.common.api.RequestCorrelationFilter;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.identity.infrastructure.security.AuthenticatedPrincipal;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Aspect
@Component
@Order(10)
public class AuditLogAspect {

    private static final Logger log = LoggerFactory.getLogger(AuditLogAspect.class);
    private final AuditLogJpaRepository auditLogRepo;
    private final TimeProvider timeProvider;

    public AuditLogAspect(AuditLogJpaRepository auditLogRepo, TimeProvider timeProvider) {
        this.auditLogRepo = auditLogRepo;
        this.timeProvider = timeProvider;
    }

    @Around("@annotation(auditedAction)")
    public Object aroundAudited(ProceedingJoinPoint joinPoint, AuditedAction auditedAction) throws Throwable {
        AuditContext.clear();
        try {
            Object result = joinPoint.proceed();
            persistAuditLog(auditedAction, joinPoint.getArgs());
            return result;
        } finally {
            AuditContext.clear();
        }
    }

    private void persistAuditLog(AuditedAction auditedAction, Object[] args) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedPrincipal principal)) {
            log.warn("Skipped audit log for {} ({}): no authenticated staff principal in SecurityContext.",
                    auditedAction.action(), auditedAction.targetType());
            return;
        }
        AuditContext.AuditDetail detail = AuditContext.getAndClear();
        UUID targetId = detail != null ? detail.targetId() : firstUuidArg(args);
        String reason = detail != null ? detail.reason() : null;
        String metadata = detail != null ? detail.metadataJson() : null;
        UUID requestId = parseRequestId();

        auditLogRepo.save(new AuditLogEntity(
                principal.subjectId(),
                auditedAction.action(),
                auditedAction.targetType(),
                targetId,
                reason,
                metadata,
                requestId,
                timeProvider.now()
        ));
    }

    private UUID firstUuidArg(Object[] args) {
        if (args == null) {
            return null;
        }
        for (Object arg : args) {
            if (arg instanceof UUID uuid) {
                return uuid;
            }
        }
        return null;
    }

    private UUID parseRequestId() {
        String raw = MDC.get(RequestCorrelationFilter.MDC_REQUEST_ID);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
