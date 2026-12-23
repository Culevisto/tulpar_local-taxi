package kg.tulpar.common.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RouteMetricsTest {

    @Test
    void enforcesStrictHalfRouteCancellationBoundary() {
        RouteMetrics justBelow = new RouteMetrics(10_000, 4_999);
        assertThat(justBelow.isCancellationAllowed()).isTrue();
        assertThat(justBelow.progressPercent()).isEqualTo(50.0); // rounded display 49.99 -> 50.0, integer guard still < 50%

        RouteMetrics at499 = new RouteMetrics(1_000, 499);
        assertThat(at499.isCancellationAllowed()).isTrue();
        assertThat(at499.progressPercent()).isEqualTo(49.9);

        RouteMetrics exactHalf = new RouteMetrics(1_000, 500);
        assertThat(exactHalf.isCancellationAllowed()).isFalse();
        assertThat(exactHalf.progressPercent()).isEqualTo(50.0);

        RouteMetrics overHalf = new RouteMetrics(7_840, 4_250);
        assertThat(overHalf.isCancellationAllowed()).isFalse();
    }
}
