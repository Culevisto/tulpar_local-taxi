package kg.tulpar.identity.infrastructure.persistence;

import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.domain.AdminUserQueryPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.UUID;

@Repository
public class AdminUserJdbcRepository implements AdminUserQueryPort {

    private final JdbcClient jdbcClient;

    public AdminUserJdbcRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    @Override
    @Transactional(readOnly = true)
    public CursorPage<AdminUserSummary> listUsers(
            UserRole role,
            AccountStatus status,
            String search,
            String cursor,
            Integer limit
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        String pat = (search == null || search.isBlank()) ? null : "%" + search.trim() + "%";

        List<AdminUserSummary> rows = jdbcClient.sql("""
                SELECT id, phone, role, first_name, last_name, gender, status,
                       rating_sum, rating_count, created_at
                FROM users
                WHERE (CAST(:role AS varchar) IS NULL OR role = CAST(:role AS varchar))
                  AND (CAST(:status AS varchar) IS NULL OR status = CAST(:status AS varchar))
                  AND (CAST(:pat AS varchar) IS NULL
                       OR phone ILIKE CAST(:pat AS varchar)
                       OR first_name ILIKE CAST(:pat AS varchar)
                       OR last_name ILIKE CAST(:pat AS varchar)
                       OR (COALESCE(first_name, '') || ' ' || COALESCE(last_name, '')) ILIKE CAST(:pat AS varchar))
                  AND (CAST(:cursorAt AS timestamptz) IS NULL OR (created_at < CAST(:cursorAt AS timestamptz)
                       OR (created_at = CAST(:cursorAt AS timestamptz) AND id < CAST(:cursorId AS uuid))))
                ORDER BY created_at DESC, id DESC
                LIMIT :limitPlusOne
                """)
                .param("role", role != null ? role.name() : null)
                .param("status", status != null ? status.name() : null)
                .param("pat", pat)
                .param("cursorAt", token != null ? Timestamp.from(token.createdAt()) : null)
                .param("cursorId", token != null ? token.id() : null)
                .param("limitPlusOne", normalizedLimit + 1)
                .query((rs, rowNum) -> {
                    int ratingCount = rs.getInt("rating_count");
                    int ratingSum = rs.getInt("rating_sum");
                    double avg = ratingCount == 0 ? 5.0 : Math.round((ratingSum * 100.0) / ratingCount) / 100.0;
                    String genderRaw = rs.getString("gender");
                    return new AdminUserSummary(
                            rs.getObject("id", UUID.class),
                            rs.getString("phone"),
                            UserRole.valueOf(rs.getString("role")),
                            rs.getString("first_name"),
                            rs.getString("last_name"),
                            genderRaw != null ? Gender.valueOf(genderRaw) : null,
                            AccountStatus.valueOf(rs.getString("status")),
                            avg,
                            ratingCount,
                            rs.getTimestamp("created_at").toInstant()
                    );
                })
                .list();

        return CursorPage.of(rows, normalizedLimit, u -> new CursorCodec.CursorToken(u.createdAt(), u.userId()));
    }
}
