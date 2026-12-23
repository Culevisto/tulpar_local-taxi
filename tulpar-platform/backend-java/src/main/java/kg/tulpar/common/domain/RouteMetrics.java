package kg.tulpar.common.domain;

/**
 * Route distance metrics enforcing exact integer arithmetic for the 50% cancellation invariant.
 */
public record RouteMetrics(int plannedDistanceMeters, int coveredDistanceMeters) {

    public RouteMetrics {
        if (plannedDistanceMeters < 0) {
            throw new IllegalArgumentException("plannedDistanceMeters must be >= 0");
        }
        if (coveredDistanceMeters < 0) {
            throw new IllegalArgumentException("coveredDistanceMeters must be >= 0");
        }
    }

    /**
     * Participant cancellation is allowed strictly below 50.0% covered route distance.
     */
    public boolean isCancellationAllowed() {
        if (plannedDistanceMeters == 0) {
            return true;
        }
        return (long) coveredDistanceMeters * 2L < (long) plannedDistanceMeters;
    }

    public double progressPercent() {
        if (plannedDistanceMeters == 0) {
            return 0.0;
        }
        double raw = Math.min(100.0, (coveredDistanceMeters * 100.0) / plannedDistanceMeters);
        return Math.round(raw * 10.0) / 10.0;
    }
}
