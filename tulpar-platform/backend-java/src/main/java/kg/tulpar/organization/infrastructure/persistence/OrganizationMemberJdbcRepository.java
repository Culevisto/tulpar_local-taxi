package kg.tulpar.organization.infrastructure.persistence;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class OrganizationMemberJdbcRepository {

    private static final int MAX_LIST_MEMBERS = 500;

    private final JdbcClient jdbcClient;
    private final TimeProvider timeProvider;

    public OrganizationMemberJdbcRepository(JdbcClient jdbcClient, TimeProvider timeProvider) {
        this.jdbcClient = jdbcClient;
        this.timeProvider = timeProvider;
    }

    @Transactional(readOnly = true)
    public Optional<OrganizationQueryPort.OrganizationSnapshot> findActiveForUser(UUID userId) {
        return jdbcClient.sql("""
                SELECT o.id, o.name, o.active
                FROM organizations o
                JOIN organization_members m ON m.organization_id = o.id
                WHERE m.user_id = :userId AND o.active = TRUE
                LIMIT 1
                """)
                .param("userId", userId)
                .query((rs, rowNum) -> new OrganizationQueryPort.OrganizationSnapshot(
                        rs.getObject("id", UUID.class),
                        rs.getString("name"),
                        rs.getBoolean("active")
                ))
                .optional();
    }

    @Transactional(readOnly = true)
    public boolean isActiveMember(UUID userId, UUID organizationId) {
        Integer found = jdbcClient.sql("""
                SELECT 1
                FROM organization_members m
                JOIN organizations o ON o.id = m.organization_id
                WHERE m.user_id = :userId
                  AND m.organization_id = :orgId
                  AND o.active = TRUE
                LIMIT 1
                """)
                .param("userId", userId)
                .param("orgId", organizationId)
                .query(Integer.class)
                .optional()
                .orElse(null);
        return found != null;
    }

    @Transactional(readOnly = true)
    public List<OrganizationAdminPort.OrganizationMemberView> listMembers(UUID orgId) {
        return jdbcClient.sql("""
                SELECT u.id, u.phone, u.first_name, u.last_name, m.added_at
                FROM organization_members m
                JOIN users u ON u.id = m.user_id
                WHERE m.organization_id = :orgId
                ORDER BY m.added_at DESC
                LIMIT :maxLimit
                """)
                .param("orgId", orgId)
                .param("maxLimit", MAX_LIST_MEMBERS)
                .query((rs, rowNum) -> new OrganizationAdminPort.OrganizationMemberView(
                        rs.getObject("id", UUID.class),
                        rs.getString("phone"),
                        rs.getString("first_name"),
                        rs.getString("last_name"),
                        rs.getTimestamp("added_at").toInstant()
                ))
                .list();
    }

    @Transactional
    public void addMember(UUID orgId, UUID userId) {
        jdbcClient.sql("""
                INSERT INTO organization_members (organization_id, user_id, added_at)
                VALUES (:orgId, :userId, :now)
                """)
                .param("orgId", orgId)
                .param("userId", userId)
                .param("now", Timestamp.from(timeProvider.now()))
                .update();
    }

    @Transactional
    public int removeMember(UUID orgId, UUID userId) {
        return jdbcClient.sql("""
                DELETE FROM organization_members WHERE organization_id = :orgId AND user_id = :userId
                """)
                .param("orgId", orgId)
                .param("userId", userId)
                .update();
    }
}
