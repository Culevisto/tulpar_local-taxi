package kg.tulpar.geo.application;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.GeoPoint;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import kg.tulpar.geo.domain.GeocodingPort;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GeoQueryServiceTest {

    @Mock
    private GeocodingPort geocodingPort;

    @Mock
    private EntryPointQueryPort entryPointPort;

    @InjectMocks
    private GeoQueryService geoQueryService;

    @Test
    void searchRejectsTooShortQueryAndOutOfBoundsBias() {
        assertThatThrownBy(() -> geoQueryService.search("a", null, null, 5, "en"))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        assertThatThrownBy(() -> geoQueryService.search("Asanbay", 40.5, 72.8, 5, "en"))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.OUTSIDE_SERVICE_AREA);
    }

    @Test
    void searchClampsLimitAndDelegatesToGeocodingPort() {
        var expected = List.of(new GeocodingPort.PlaceSuggestion(
                "pl-1", "Asanbay Park", "Tokombaev St", 42.815, 74.618, List.of()));
        GeoPoint expectedBias = new GeoPoint(42.8746, 74.5698);
        when(geocodingPort.search(eq("Asanbay"), eq(expectedBias), eq(20), eq("ky")))
                .thenReturn(expected);

        List<GeocodingPort.PlaceSuggestion> result = geoQueryService.search(
                "Asanbay", 42.8746, 74.5698, 99, "ky");

        assertThat(result).hasSize(1);
        verify(geocodingPort).search("Asanbay", expectedBias, 20, "ky");
    }

    @Test
    void nearbyEntryPointsDefaultsRadiusAndValidatesRange() {
        GeoPoint point = new GeoPoint(42.8746, 74.5698);
        var entry = new EntryPointQueryPort.NearbyEntryPoint(
                UUID.randomUUID(), "Асанбай — 2-дарбаза", "Tokombaev 1", 42.8747, 74.5699, "B2", null, 18);
        when(entryPointPort.findNearby(point, 500, "ky")).thenReturn(List.of(entry));

        assertThat(geoQueryService.nearbyEntryPoints(42.8746, 74.5698, null, "ky")).hasSize(1);

        assertThatThrownBy(() -> geoQueryService.nearbyEntryPoints(42.8746, 74.5698, 5000, "en"))
                .isInstanceOf(TulparException.class)
                .extracting(e -> ((TulparException) e).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }
}
