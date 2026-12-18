package kg.tulpar.admin.infrastructure.persistence;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AuditLogJpaRepository extends JpaRepository<AuditLogEntity, UUID> {

    @Query("""
            select a from AuditLogEntity a
            where (:actorId is null or a.staffId = :actorId)
              and (:action is null or a.action = :action)
              and (:targetType is null or a.targetType = :targetType)
              and (:fromTime is null or a.createdAt >= :fromTime)
              and (:toTime is null or a.createdAt <= :toTime)
              and (:cursorCreatedAt is null or (a.createdAt < :cursorCreatedAt or (a.createdAt = :cursorCreatedAt and a.id < :cursorId)))
            order by a.createdAt desc, a.id desc
            """)
    List<AuditLogEntity> findWithFilters(
            @Param("actorId") UUID actorId,
            @Param("action") String action,
            @Param("targetType") String targetType,
            @Param("fromTime") Instant fromTime,
            @Param("toTime") Instant toTime,
            @Param("cursorCreatedAt") Instant cursorCreatedAt,
            @Param("cursorId") UUID cursorId,
            Pageable pageable
    );
}
