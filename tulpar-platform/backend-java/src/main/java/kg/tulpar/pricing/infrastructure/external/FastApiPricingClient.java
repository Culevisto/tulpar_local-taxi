package kg.tulpar.pricing.infrastructure.external;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.CarClass;
import kg.tulpar.common.domain.enums.OrderType;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.pricing.domain.PricingEngineClientPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Component
public class FastApiPricingClient implements PricingEngineClientPort {

    private static final Logger log = LoggerFactory.getLogger(FastApiPricingClient.class);

    public record FastApiCalculateRequest(
            List<EngineStop> stops,
            List<CarClass> carClasses,
            OrderType orderType,
            Instant timestampUtc
    ) {
    }

    private final RestClient restClient;
    private final CircuitBreaker circuitBreaker;

    @Autowired
    public FastApiPricingClient(TulparProperties properties) {
        this(buildRestClient(properties.mlServiceUrl()));
    }

    FastApiPricingClient(RestClient restClient) {
        this.restClient = restClient;
        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .failureRateThreshold(50)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .waitDurationInOpenState(Duration.ofSeconds(15))
                .build();
        this.circuitBreaker = CircuitBreaker.of("pricingEngine", cbConfig);
    }

    private static RestClient buildRestClient(String baseUrl) {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofSeconds(2));
        rf.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(rf)
                .build();
    }

    @Override
    public EngineCalculationResult calculate(
            List<EngineStop> stops,
            List<CarClass> carClasses,
            OrderType orderType,
            Instant timestampUtc
    ) {
        FastApiCalculateRequest payload = new FastApiCalculateRequest(stops, carClasses, orderType, timestampUtc);
        try {
            return circuitBreaker.executeSupplier(() -> callPricingApi(payload));
        } catch (CallNotPermittedException ex) {
            log.warn("Pricing engine circuit breaker open: {}", ex.getMessage());
            throw new TulparException(
                    ErrorCode.ROUTING_SERVICE_UNAVAILABLE,
                    "Pricing engine is temporarily unavailable."
            );
        }
    }

    private EngineCalculationResult callPricingApi(FastApiCalculateRequest payload) {
        try {
            EngineCalculationResult response = restClient.post()
                    .uri("/internal/v1/pricing/calculate")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(EngineCalculationResult.class);
            if (response == null || response.estimates() == null || response.estimates().isEmpty()) {
                throw new TulparException(
                        ErrorCode.ROUTING_SERVICE_UNAVAILABLE,
                        "Pricing engine returned an empty calculation result."
                );
            }
            return response;
        } catch (TulparException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.error("FastAPI pricing calculation failed: {}", ex.getMessage());
            throw new TulparException(
                    ErrorCode.ROUTING_SERVICE_UNAVAILABLE,
                    "Failed to calculate route pricing."
            );
        }
    }
}
