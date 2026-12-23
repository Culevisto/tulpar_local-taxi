package kg.tulpar.admin.domain;

import java.util.List;
import java.util.Set;

public interface SystemSettingsPort {

    record SettingsView(
            double commissionRatePercent,
            int dispatchOfferTimeoutSeconds,
            int quoteTtlSeconds,
            List<String> allowedKgPhonePrefixes
    ) {
    }

    int commissionRateBps();

    int dispatchOfferTimeoutSeconds();

    int quoteTtlSeconds();

    Set<String> allowedKgPrefixes();

    SettingsView getSettings();
}
