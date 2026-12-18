package kg.tulpar.identity.domain;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Optional;
import java.util.Set;

@Configuration
public class IdentityDefaultPortsConfig {

    private static final Set<String> DEFAULT_KG_PREFIXES = Set.of(
            "220", "221", "222", "223", "224", "225", "226", "227",
            "500", "501", "502", "503", "504", "505", "507", "508", "509",
            "550", "551", "552", "553", "554", "555", "556", "557", "558", "559",
            "700", "701", "702", "703", "704", "705", "706", "707", "708", "709",
            "755",
            "770", "771", "772", "773", "774", "775", "776", "777", "778", "779",
            "990", "995", "997", "998", "999"
    );

    @Bean
    @ConditionalOnMissingBean(AllowedPhonePrefixProvider.class)
    public AllowedPhonePrefixProvider defaultAllowedPhonePrefixProvider() {
        return () -> DEFAULT_KG_PREFIXES;
    }

    @Bean
    @ConditionalOnMissingBean(UserOrganizationLookupPort.class)
    public UserOrganizationLookupPort defaultUserOrganizationLookupPort() {
        return userId -> Optional.empty();
    }
}
