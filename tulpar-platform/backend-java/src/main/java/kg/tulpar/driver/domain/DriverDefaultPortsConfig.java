package kg.tulpar.driver.domain;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.UUID;

@Configuration
public class DriverDefaultPortsConfig {

    @Bean
    @ConditionalOnMissingBean(DriverFinanceLookupPort.class)
    public DriverFinanceLookupPort defaultDriverFinanceLookupPort() {
        return new DriverFinanceLookupPort() {
            @Override
            public long currentBalanceMinorUnits(UUID driverId) {
                return 0L;
            }

            @Override
            public List<LedgerEntryPreview> recentLedgerEntries(UUID driverId, int limit) {
                return List.of();
            }
        };
    }
}
