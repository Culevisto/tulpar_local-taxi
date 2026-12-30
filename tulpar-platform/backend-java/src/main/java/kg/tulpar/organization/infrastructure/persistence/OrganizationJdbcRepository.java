package kg.tulpar.organization.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class OrganizationJdbcRepository {

    private final JdbcClient jdbcClient;
    private final TimeProvider timeProvider;

    public OrganizationJdbcRepository(JdbcClient jdbcClient, TimeProvider timeProvider) {
        this.jdbcClient = jdbcClient;
        this.timeProvider = timeProvider;
    }

    @Transactional(readOnly = true)
    public Optional<OrganizationQueryPort.OrganizationSnapshot> findById(UUID organizationId) {
        return jdbcClient.sql("SELECT id, name, active FROM organizations WHERE id = :orgId")
                .param("orgId", organizationId)
                .query((rs, rowNum) -> new OrganizationQueryPort.OrganizationSnapshot(
                        rs.getObject("id", UUID.class),
                        rs.getString("name"),
                        rs.getBoolean("active")
                ))
                .optional();
    }

    @Transactional(readOnly = true)
    public Optional<OrganizationAdminPort.OrganizationDetail> findDetailById(UUID orgId) {
        return jdbcClient.sql("""
                SELECT id, name, tax_id, billing_email, contact_phone, active, created_at
                FROM organizations WHERE id = :id
                """)
                .param("id", orgId)
                .query((rs, rowNum) -> new OrganizationAdminPort.OrganizationDetail(
                        rs.getObject("id", UUID.class),
                        rs.getString("name"),
                        rs.getString("tax_id"),
                        rs.getString("billing_email"),
                        rs.getString("contact_phone"),
                        rs.getBoolean("active"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .optional();
    }

    @Transactional(readOnly = true)
    public CursorPage<OrganizationAdminPort.OrganizationDetail> listOrganizations(
            String search, String cursor, Integer limit
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        String pat = (search == null || search.isBlank()) ? null : "%" + search.trim() + "%";
        List<OrganizationAdminPort.OrganizationDetail> rows = jdbcClient.sql("""
                SELECT id, name, tax_id, billing_email, contact_phone, active, created_at
                FROM organizations
                WHERE (CAST(:pat AS varchar) IS NULL OR name ILIKE CAST(:pat AS varchar)
                       OR tax_id ILIKE CAST(:pat AS varchar) OR billing_email ILIKE CAST(:pat AS varchar))
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (created_at < CAST(:cursorAt AS timestamptz)
                       OR (created_at = CAST(:cursorAt AS timestamptz) AND id < CAST(:cursorId AS uuid))))
                ORDER BY created_at DESC, id DESC
                LIMIT :limitPlusOne
                """)
                .param("pat", pat)
                .param("cursorAt", token != null ? Timestamp.from(token.createdAt()) : null)
                .param("cursorId", token != null ? token.id() : null)
                .param("limitPlusOne", normalizedLimit + 1)
                .query((rs, rowNum) -> new OrganizationAdminPort.OrganizationDetail(
                        rs.getObject("id", UUID.class),
                        rs.getString("name"),
                        rs.getString("tax_id"),
                        rs.getString("billing_email"),
                        rs.getString("contact_phone"),
                        rs.getBoolean("active"),
                        rs.getTimestamp("created_at").toInstant()
                ))
                .list();

        return CursorPage.of(rows, normalizedLimit, r -> new CursorCodec.CursorToken(r.createdAt(), r.id()));
    }

    @Transactional
    public UUID insertOrganization(String name, String taxId, String billingEmail, String contactPhone) {
        UUID id = UUID.randomUUID();
        Instant now = timeProvider.now();
        jdbcClient.sql("""
                INSERT INTO organizations (id, name, tax_id, billing_email, contact_phone, active, created_at, updated_at)
                VALUES (:id, :name, :taxId, :billingEmail, :contactPhone, TRUE, :now, :now)
                """)
                .param("id", id)
                .param("name", name)
                .param("taxId", taxId)
                .param("billingEmail", billingEmail)
                .param("contactPhone", contactPhone)
                .param("now", Timestamp.from(now))
                .update();
        return id;
    }

    @Transactional
    public int updateOrganization(
            UUID orgId,
            String name,
            String billingEmail,
            String contactPhone,
            boolean clearContactPhone,
            Boolean active
    ) {
        return jdbcClient.sql("""
                UPDATE organizations
                SET name = COALESCE(CAST(:name AS varchar), name),
                    billing_email = COALESCE(CAST(:billingEmail AS varchar), billing_email),
                    contact_phone = CASE
                        WHEN :clearContactPhone THEN NULL
                        ELSE COALESCE(CAST(:contactPhone AS varchar), contact_phone)
                    END,
                    active = COALESCE(CAST(:active AS boolean), active),
                    updated_at = :now
                WHERE id = :id
                """)
                .param("name", name)
                .param("billingEmail", billingEmail)
                .param("contactPhone", contactPhone)
                .param("clearContactPhone", clearContactPhone)
                .param("active", active)
                .param("now", Timestamp.from(timeProvider.now()))
                .param("id", orgId)
                .update();
    }
}
