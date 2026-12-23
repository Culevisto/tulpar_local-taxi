package kg.tulpar.pricing.infrastructure.external;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.CongestionLevel;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.domain.enums.TrafficSource;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.http.HttpMethod.POST;

class FastApiPricingClientTest {

    @Test
    void parsesFastApiContractAndOpensCircuitBreakerOnFailures() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://ml-simulator-python:8000");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        FastApiPricingClient client = new FastApiPricingClient(builder.build());

        server.expect(requestTo("http://ml-simulator-python:8000/internal/v1/pricing/calculate"))
                .andExpect(method(POST))
                .andExpect(jsonPath("$.orderType").value("SINGLE"))
                .andExpect(jsonPath("$.carClasses[0]").value("ECONOMY"))
                .andRespond(withSuccess("""
                        {
                          "pricingVersion": "v1.2.0",
                          "distanceMeters": 7840,
                          "freeFlowDurationSeconds": 840,
                          "trafficAdjustedDurationSeconds": 1290,
                          "congestionRatio": 0.65,
                          "congestionLevel": "MODERATE",
                          "trafficSource": "TOMTOM_LIVE",
                          "routePolyline": "a~l~Fjk~uO",
                          "estimates": [
                            {
                              "carClass": "ECONOMY",
                              "currency": "KGS",
                              "totalAmountMinorUnits": 21500,
                              "breakdown": {
                                "baseFareMinorUnits": 7000,
                                "distanceFareMinorUnits": 9400,
                                "timeFareMinorUnits": 3100,
                                "trafficAdjustmentMinorUnits": 2000,
                                "multiStopFeeMinorUnits": 0
                              }
                            }
                          ]
                        }
                        """, MediaType.APPLICATION_JSON));

        List<PricingEngineClientPort.EngineStop> stops = List.of(
                new PricingEngineClientPort.EngineStop(42.81842, 74.62891),
                new PricingEngineClientPort.EngineStop(42.87592, 74.60371)
        );
        var result = client.calculate(
                stops, List.of(CarClass.ECONOMY), OrderType.SINGLE, Instant.parse("2026-12-18T14:30:00Z"));
        assertThat(result.trafficSource()).isEqualTo(TrafficSource.TOMTOM_LIVE);
        assertThat(result.congestionLevel()).isEqualTo(CongestionLevel.MODERATE);
        assertThat(result.estimates().getFirst().totalAmountMinorUnits()).isEqualTo(21500);
        server.verify();

        // Trigger circuit breaker failures cleanly -> mapped to ROUTING_SERVICE_UNAVAILABLE
        server.reset();
        for (int i = 0; i < 6; i++) {
            server.expect(requestTo("http://ml-simulator-python:8000/internal/v1/pricing/calculate"))
                    .andRespond(withServerError());
        }
        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> client.calculate(
                    stops, List.of(CarClass.ECONOMY), OrderType.SINGLE, Instant.now()))
                    .isInstanceOf(TulparException.class)
                    .extracting(e -> ((TulparException) e).getErrorCode())
                    .isEqualTo(ErrorCode.ROUTING_SERVICE_UNAVAILABLE);
        }
    }
}
