package kg.tulpar.trip.domain;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.RouteMetrics;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.TripStatus;

import java.util.Map;
import java.util.Set;

/**
 * Pure domain state machine enforcing valid driver transitions and exact 50% cancellation thresholds.
 */
public final class TripStateMachine {

    private static final Map<TripStatus, TripStatus> ALLOWED_DRIVER_STEP = Map.of(
            TripStatus.DRIVER_ASSIGNED, TripStatus.DRIVER_EN_ROUTE,
            TripStatus.DRIVER_EN_ROUTE, TripStatus.DRIVER_ARRIVED,
            TripStatus.DRIVER_ARRIVED, TripStatus.IN_PROGRESS,
            TripStatus.IN_PROGRESS, TripStatus.COMPLETED
    );

    private static final Set<TripStatus> PARTICIPANT_CANCELLABLE_STATES = Set.of(
            TripStatus.CREATED,
            TripStatus.SEARCHING_DRIVER,
            TripStatus.DRIVER_ASSIGNED,
            TripStatus.DRIVER_EN_ROUTE,
            TripStatus.DRIVER_ARRIVED,
            TripStatus.IN_PROGRESS
    );

    private TripStateMachine() {
    }

    public static TripStatus validateDriverTransition(TripStatus current, TripStatus target) {
        if (current == null || target == null) {
            throw new TulparException(ErrorCode.INVALID_TRIP_TRANSITION, "Trip status must not be null.");
        }
        TripStatus expectedNext = ALLOWED_DRIVER_STEP.get(current);
        if (expectedNext != target) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "Transition from " + current + " to " + target + " is not permitted."
            );
        }
        return target;
    }

    public static boolean isParticipantCancellationAllowed(
            TripStatus currentStatus,
            int plannedDistanceMeters,
            int coveredDistanceMeters
    ) {
        if (currentStatus == null || !PARTICIPANT_CANCELLABLE_STATES.contains(currentStatus)) {
            return false;
        }
        return currentStatus != TripStatus.IN_PROGRESS
                || new RouteMetrics(plannedDistanceMeters, coveredDistanceMeters).isCancellationAllowed();
    }

    public static void assertParticipantCanCancel(
            TripStatus currentStatus,
            int plannedDistanceMeters,
            int coveredDistanceMeters
    ) {
        if (currentStatus == null || !PARTICIPANT_CANCELLABLE_STATES.contains(currentStatus)) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "Trip in status " + currentStatus + " cannot be cancelled."
            );
        }
        if (currentStatus == TripStatus.IN_PROGRESS
                && !new RouteMetrics(plannedDistanceMeters, coveredDistanceMeters).isCancellationAllowed()) {
            throw new TulparException(
                    ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED,
                    "Cancellation is disabled once 50% or more of the planned route is covered."
            );
        }
    }

    public static void assertStaffCanForceCancel(TripStatus currentStatus) {
        if (currentStatus == null || currentStatus.isTerminal()) {
            throw new TulparException(
                    ErrorCode.INVALID_TRIP_TRANSITION,
                    "Cannot force-cancel a trip that is already in terminal state " + currentStatus + "."
            );
        }
    }
}
