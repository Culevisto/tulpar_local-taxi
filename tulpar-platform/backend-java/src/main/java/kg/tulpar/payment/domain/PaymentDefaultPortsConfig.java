package kg.tulpar.payment.domain;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PaymentDefaultPortsConfig {

    private static final int DEFAULT_COMMISSION_RATE_BPS = 300;

    @Bean
    @ConditionalOnMissingBean(CommissionRateProvider.class)
    public CommissionRateProvider defaultCommissionRateProvider() {
        return () -> DEFAULT_COMMISSION_RATE_BPS;
    }
}
