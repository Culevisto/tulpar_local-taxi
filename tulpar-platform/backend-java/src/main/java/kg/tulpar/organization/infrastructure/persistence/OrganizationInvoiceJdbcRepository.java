package kg.tulpar.organization.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.organization.domain.OrganizationAdminPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

@Repository
public class OrganizationInvoiceJdbcRepository {

    private static final ZoneId BISHKEK_ZONE = ZoneId.of("Asia/Bishkek");

    private final JdbcClient jdbcClient;

    public OrganizationInvoiceJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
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
        record RawInvoiceRow(UUID id, UUID tripId, long amountMinor, String status, Instant billedAt) {
        }
        List<RawInvoiceRow> rows = jdbcClient.sql("""
                SELECT id, trip_id, amount_minor, status, billed_at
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
                        rs.getObject("trip_id", UUID.class),
                        rs.getLong("amount_minor"),
                        rs.getString("status"),
                        rs.getTimestamp("billed_at").toInstant()
                ))
                .list();

        CursorPage<RawInvoiceRow> paged = CursorPage.of(
                rows, normalizedLimit, r -> new CursorCodec.CursorToken(r.billedAt(), r.id()));
        List<OrganizationAdminPort.OrganizationInvoicePeriodSummary> mapped = paged.items().stream()
                .map(r -> {
                    var date = r.billedAt().atZone(BISHKEK_ZONE).toLocalDate();
                    return new OrganizationAdminPort.OrganizationInvoicePeriodSummary(
                            r.id(), r.tripId(), date, date, 1, r.amountMinor(), r.status());
                })
                .toList();
        return new CursorPage<>(mapped, paged.pageInfo());
    }
}
