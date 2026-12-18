package kg.tulpar.common.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeoPointTest {

    @Test
    void acceptsPointsInsideBishkekServiceBox() {
        GeoPoint center = new GeoPoint(42.8746, 74.5698).requireWithinBishkek();
        assertThat(center.isWithinBishkek()).isTrue();
    }

    @Test
    void rejectsPointsOutsideBishkekWithOutsideServiceAreaError() {
        GeoPoint osh = new GeoPoint(40.5140, 72.8161);
        assertThat(osh.isWithinBishkek()).isFalse();
        assertThatThrownBy(osh::requireWithinBishkek)
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.OUTSIDE_SERVICE_AREA);
    }

    @Test
    void rejectsInvalidWgs84Coordinates() {
        assertThatThrownBy(() -> new GeoPoint(95.0, 74.5))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }
}
