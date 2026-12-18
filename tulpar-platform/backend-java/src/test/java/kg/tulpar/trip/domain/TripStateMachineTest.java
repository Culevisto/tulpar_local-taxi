package kg.tulpar.trip.domain;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.TripStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TripStateMachineTest {

    @Test
    void validatesSequentialDriverStateTransitions() {
        assertThat(TripStateMachine.validateDriverTransition(TripStatus.DRIVER_ASSIGNED, TripStatus.DRIVER_EN_ROUTE))
                .isEqualTo(TripStatus.DRIVER_EN_ROUTE);
        assertThat(TripStateMachine.validateDriverTransition(TripStatus.DRIVER_EN_ROUTE, TripStatus.DRIVER_ARRIVED))
                .isEqualTo(TripStatus.DRIVER_ARRIVED);
        assertThat(TripStateMachine.validateDriverTransition(TripStatus.DRIVER_ARRIVED, TripStatus.IN_PROGRESS))
                .isEqualTo(TripStatus.IN_PROGRESS);
        assertThat(TripStateMachine.validateDriverTransition(TripStatus.IN_PROGRESS, TripStatus.COMPLETED))
                .isEqualTo(TripStatus.COMPLETED);

        assertThatThrownBy(() -> TripStateMachine.validateDriverTransition(TripStatus.DRIVER_ASSIGNED, TripStatus.IN_PROGRESS))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_TRIP_TRANSITION);

        assertThatThrownBy(() -> TripStateMachine.validateDriverTransition(TripStatus.COMPLETED, TripStatus.CANCELLED))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_TRIP_TRANSITION);
    }

    @Test
    void enforcesExactFiftyPercentCancellationBoundaryUsingIntegerMath() {
        // 4999 / 10000 = 49.99% -> allowed
        assertThatCode(() -> TripStateMachine.assertParticipantCanCancel(TripStatus.IN_PROGRESS, 10_000, 4_999))
                .doesNotThrowAnyException();

        // 5000 / 10000 = 50.00% -> blocked
        assertThatThrownBy(() -> TripStateMachine.assertParticipantCanCancel(TripStatus.IN_PROGRESS, 10_000, 5_000))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.TRIP_CANCELLATION_THRESHOLD_EXCEEDED);

        // Pre-IN_PROGRESS always allowed
        assertThatCode(() -> TripStateMachine.assertParticipantCanCancel(TripStatus.DRIVER_ARRIVED, 10_000, 0))
                .doesNotThrowAnyException();

        // Staff force-cancel works even at 80% IN_PROGRESS, but rejects terminal states
        assertThatCode(() -> TripStateMachine.assertStaffCanForceCancel(TripStatus.IN_PROGRESS))
                .doesNotThrowAnyException();

        assertThatThrownBy(() -> TripStateMachine.assertStaffCanForceCancel(TripStatus.COMPLETED))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_TRIP_TRANSITION);
    }
}
