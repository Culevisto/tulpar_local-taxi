package kg.tulpar.pricing.domain;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PricingDefaultPortsConfig {

    private static final int DEFAULT_QUOTE_TTL_SECONDS = 300;

    @Bean
    @ConditionalOnMissingBean(QuoteTtlProvider.class)
    public QuoteTtlProvider defaultQuoteTtlProvider() {
        return () -> DEFAULT_QUOTE_TTL_SECONDS;
    }
}
