package kg.tulpar.organization.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.api.PageInfo;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import kg.tulpar.organization.domain.OrganizationQueryPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneOffset;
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

        boolean hasNext = rows.size() > normalizedLimit;
        List<OrganizationAdminPort.OrganizationDetail> page = hasNext ? rows.subList(0, normalizedLimit) : rows;
        String nextCursor = hasNext && !page.isEmpty()
                ? CursorCodec.encode(new CursorCodec.CursorToken(page.getLast().createdAt(), page.getLast().id()))
                : null;
        return new CursorPage<>(page, new PageInfo(nextCursor, hasNext, normalizedLimit));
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
    public int updateOrganization(UUID orgId, String name, String billingEmail, String contactPhone, Boolean active) {
        return jdbcClient.sql("""
                UPDATE organizations
                SET name = COALESCE(CAST(:name AS varchar), name),
                    billing_email = COALESCE(CAST(:billingEmail AS varchar), billing_email),
                    contact_phone = COALESCE(CAST(:contactPhone AS varchar), contact_phone),
                    active = COALESCE(CAST(:active AS boolean), active),
                    updated_at = :now
                WHERE id = :id
                """)
                .param("name", name)
                .param("billingEmail", billingEmail)
                .param("contactPhone", contactPhone)
                .param("active", active)
                .param("now", Timestamp.from(timeProvider.now()))
                .param("id", orgId)
                .update();
    }

    @Transactional(readOnly = true)
    public List<OrganizationAdminPort.OrganizationMemberView> listMembers(UUID orgId) {
        return jdbcClient.sql("""
                SELECT u.id, u.phone, u.first_name, u.last_name, m.added_at
                FROM organization_members m
                JOIN users u ON u.id = m.user_id
                WHERE m.organization_id = :orgId
                ORDER BY m.added_at DESC
                """)
                .param("orgId", orgId)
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

    @Transactional
    public void recordTripInvoice(UUID orgId, UUID tripId, long amountMinorUnits, Instant billedAt) {
        jdbcClient.sql("""
                INSERT INTO organization_invoices (id, organization_id, trip_id, amount_minor, status, billed_at)
                VALUES (:id, :orgId, :tripId, :amount, 'UNPAID', :billedAt)
                ON CONFLICT (trip_id) DO NOTHING
                """)
                .param("id", UUID.randomUUID())
                .param("orgId", orgId)
                .param("tripId", tripId)
                .param("amount", amountMinorUnits)
                .param("billedAt", Timestamp.from(billedAt))
                .update();
    }

    @Transactional(readOnly = true)
    public CursorPage<OrganizationAdminPort.OrganizationInvoicePeriodSummary> listInvoices(
            UUID orgId, String cursor, Integer limit
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        record RawInvoiceRow(UUID id, long amountMinor, String status, Instant billedAt) {
        }
        List<RawInvoiceRow> rows = jdbcClient.sql("""
                SELECT id, amount_minor, status, billed_at
                FROM organization_invoices
                WHERE organization_id = :orgId
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (billed_at < CAST(:cursorAt AS timestamptz)
                       OR (billed_at = CAST(:cursorAt AS timestamptz) AND id < CAST(:cursorId AS uuid))))
                ORDER BY billed_at DESC, id DESC
                LIMIT :limitPlusOne
                """)
                .param("orgId", orgId)
                .param("cursorAt", token != null ? Timestamp.from(token.createdAt()) : null)
                .param("cursorId", token != null ? token.id() : null)
                .param("limitPlusOne", normalizedLimit + 1)
                .query((rs, rowNum) -> new RawInvoiceRow(
                        rs.getObject("id", UUID.class),
                        rs.getLong("amount_minor"),
                        rs.getString("status"),
                        rs.getTimestamp("billed_at").toInstant()
                ))
                .list();

        boolean hasNext = rows.size() > normalizedLimit;
        List<RawInvoiceRow> sliced = hasNext ? rows.subList(0, normalizedLimit) : rows;
        List<OrganizationAdminPort.OrganizationInvoicePeriodSummary> mapped = sliced.stream()
                .map(r -> {
                    var date = r.billedAt().atZone(ZoneOffset.ofHours(6)).toLocalDate();
                    return new OrganizationAdminPort.OrganizationInvoicePeriodSummary(
                            r.id(), date, date, 1, r.amountMinor(), r.status());
                })
                .toList();
        String nextCursor = hasNext && !sliced.isEmpty()
                ? CursorCodec.encode(new CursorCodec.CursorToken(sliced.getLast().billedAt(), sliced.getLast().id()))
                : null;
        return new CursorPage<>(mapped, new PageInfo(nextCursor, hasNext, normalizedLimit));
    }
}
