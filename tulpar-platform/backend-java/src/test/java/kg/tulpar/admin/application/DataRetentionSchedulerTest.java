package kg.tulpar.admin.application;

import kg.tulpar.common.domain.TimeProvider;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DataRetentionSchedulerTest {

    @Test
    void executesRetentionCleanupWithExpectedCutoffs() {
        Instant now = Instant.parse("2026-12-18T03:15:00Z");
        TimeProvider tp = new TimeProvider() {
            @Override
            public Instant now() {
                return now;
            }

            @Override
            public Clock clock() {
                return Clock.fixed(now, ZoneOffset.UTC);
            }
        };

        JdbcClient jdbc = mock(JdbcClient.class);
        JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
        when(jdbc.sql(anyString())).thenReturn(spec);
        when(spec.param(anyString(), any())).thenReturn(spec);
        when(spec.update()).thenReturn(0);

        new DataRetentionScheduler(jdbc, tp).pruneExpiredOperationalData();

        verify(jdbc, times(4)).sql(anyString());
        verify(spec).param("cutoff", Timestamp.from(now.minus(90, ChronoUnit.DAYS)));
        verify(spec).param("cutoff", Timestamp.from(now.minus(24, ChronoUnit.HOURS)));
        verify(spec).param("cutoff", Timestamp.from(now.minus(37, ChronoUnit.DAYS)));
        verify(spec).param("now", Timestamp.from(now));
        verify(spec, times(4)).param("batchLimit", 5000);
    }
}
