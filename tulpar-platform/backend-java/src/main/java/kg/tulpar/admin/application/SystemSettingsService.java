package kg.tulpar.admin.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.admin.domain.SystemSettingsPort;
import kg.tulpar.admin.infrastructure.persistence.SystemSettingEntity;
import kg.tulpar.admin.infrastructure.persistence.SystemSettingJpaRepository;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.PhoneNumber;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.identity.domain.AllowedPhonePrefixProvider;
import kg.tulpar.payment.domain.CommissionRateProvider;
import kg.tulpar.pricing.domain.QuoteTtlProvider;
import kg.tulpar.trip.domain.DispatchSettingsPort;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@Primary
public class SystemSettingsService implements
        SystemSettingsPort,
        AllowedPhonePrefixProvider,
        QuoteTtlProvider,
        DispatchSettingsPort,
        CommissionRateProvider {

    public static final String KEY_COMMISSION_BPS = "commission_rate_bps";
    public static final String KEY_OFFER_TIMEOUT_S = "dispatch_offer_timeout_s";
    public static final String KEY_QUOTE_TTL_S = "quote_ttl_s";
    public static final String KEY_ALLOWED_PREFIXES = "allowed_kg_prefixes";

    private static final int DEFAULT_COMMISSION_BPS = 300;
    private static final int DEFAULT_OFFER_TIMEOUT_S = 20;
    private static final int DEFAULT_QUOTE_TTL_S = 300;

    private final SystemSettingJpaRepository settingsRepo;
    private final ObjectMapper objectMapper;
    private final TimeProvider timeProvider;

    private final Cache<String, SettingsView> settingsCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(2))
            .maximumSize(4)
            .build();

    public SystemSettingsService(
            SystemSettingJpaRepository settingsRepo,
            ObjectMapper objectMapper,
            TimeProvider timeProvider
    ) {
        this.settingsRepo = settingsRepo;
        this.objectMapper = objectMapper;
        this.timeProvider = timeProvider;
    }

    @Override
    public int commissionRateBps() {
        return BigDecimal.valueOf(getSettings().commissionRatePercent())
                .multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP)
                .intValueExact();
    }

    @Override
    public int dispatchOfferTimeoutSeconds() {
        return getSettings().dispatchOfferTimeoutSeconds();
    }

    @Override
    public int quoteTtlSeconds() {
        return getSettings().quoteTtlSeconds();
    }

    @Override
    public Set<String> allowedKgPrefixes() {
        return Set.copyOf(getSettings().allowedKgPhonePrefixes());
    }

    @Override
    public Set<String> allowedPrefixes() {
        return allowedKgPrefixes();
    }

    @Override
    @Transactional(readOnly = true)
    public SettingsView getSettings() {
        return settingsCache.get("all", k -> loadSettingsFromDb());
    }

    @Transactional
    @AuditedAction(action = "UPDATE_SYSTEM_SETTINGS", targetType = "SYSTEM_SETTING")
    public SettingsView updateSettings(
            UUID actorStaffId,
            Double commissionRatePercent,
            Integer dispatchOfferTimeoutSeconds,
            Integer quoteTtlSeconds,
            List<String> allowedKgPhonePrefixes
    ) {
        Instant now = timeProvider.now();
        SettingsView before = loadSettingsFromDb();
        if (commissionRatePercent != null) {
            if (commissionRatePercent < 0.0 || commissionRatePercent > 50.0) {
                throw new TulparException(
                        ErrorCode.VALIDATION_ERROR,
                        "commissionRatePercent must be in [0, 50].",
                        List.of(new kg.tulpar.common.domain.FieldValidationError(
                                "commissionRatePercent", "OUT_OF_RANGE", "Must be between 0 and 50"))
                );
            }
            int bps = BigDecimal.valueOf(commissionRatePercent)
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP)
                    .intValueExact();
            saveSetting(KEY_COMMISSION_BPS, String.valueOf(bps), actorStaffId, now);
        }
        if (dispatchOfferTimeoutSeconds != null) {
            if (dispatchOfferTimeoutSeconds < 5 || dispatchOfferTimeoutSeconds > 120) {
                throw new TulparException(
                        ErrorCode.VALIDATION_ERROR,
                        "dispatchOfferTimeoutSeconds must be in [5, 120].",
                        List.of(new kg.tulpar.common.domain.FieldValidationError(
                                "dispatchOfferTimeoutSeconds", "OUT_OF_RANGE", "Must be between 5 and 120"))
                );
            }
            saveSetting(KEY_OFFER_TIMEOUT_S, String.valueOf(dispatchOfferTimeoutSeconds), actorStaffId, now);
        }
        if (quoteTtlSeconds != null) {
            if (quoteTtlSeconds < 60 || quoteTtlSeconds > 1800) {
                throw new TulparException(
                        ErrorCode.VALIDATION_ERROR,
                        "quoteTtlSeconds must be in [60, 1800].",
                        List.of(new kg.tulpar.common.domain.FieldValidationError(
                                "quoteTtlSeconds", "OUT_OF_RANGE", "Must be between 60 and 1800"))
                );
            }
            saveSetting(KEY_QUOTE_TTL_S, String.valueOf(quoteTtlSeconds), actorStaffId, now);
        }
        if (allowedKgPhonePrefixes != null) {
            if (allowedKgPhonePrefixes.isEmpty()) {
                throw new TulparException(
                        ErrorCode.VALIDATION_ERROR,
                        "allowedKgPhonePrefixes must not be empty.",
                        List.of(new kg.tulpar.common.domain.FieldValidationError(
                                "allowedKgPhonePrefixes", "EMPTY_PREFIX_LIST", "At least one 3-digit prefix is required"))
                );
            }
            for (String prefix : allowedKgPhonePrefixes) {
                if (prefix == null || !prefix.matches("^[0-9]{3}$")) {
                    throw new TulparException(
                            ErrorCode.VALIDATION_ERROR,
                            "Each prefix must be 3 digits.",
                            List.of(new kg.tulpar.common.domain.FieldValidationError(
                                    "allowedKgPhonePrefixes", "INVALID_PREFIX", "Each prefix must be exactly 3 digits"))
                    );
                }
            }
            try {
                saveSetting(KEY_ALLOWED_PREFIXES, objectMapper.writeValueAsString(allowedKgPhonePrefixes), actorStaffId, now);
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to serialize prefixes", ex);
            }
        }

        // Invalidate cache AFTER commit so concurrent readers never observe uncommitted values if TX rolls back.
        invalidateCacheAfterCommit();
        SettingsView after = loadSettingsFromDb();
        String diffJson = null;
        try {
            diffJson = objectMapper.writeValueAsString(Map.of("before", before, "after", after));
        } catch (Exception ignored) {
            // Keep audit entry even if diff serialization unexpectedly fails.
        }
        AuditContext.set(null, "Updated system settings", diffJson);
        return after;
    }

    private void invalidateCacheAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    settingsCache.invalidateAll();
                }
            });
        } else {
            settingsCache.invalidateAll();
        }
    }

    private void saveSetting(String key, String json, UUID staffId, Instant now) {
        SystemSettingEntity entity = settingsRepo.findById(key)
                .map(existing -> {
                    existing.updateValue(json, staffId, now);
                    return existing;
                })
                .orElseGet(() -> new SystemSettingEntity(key, json, staffId, now));
        settingsRepo.save(entity);
    }

    private SettingsView loadSettingsFromDb() {
        var map = settingsRepo.findAll().stream()
                .collect(java.util.stream.Collectors.toMap(
                        SystemSettingEntity::getKey, SystemSettingEntity::getValueJson));
        int bps = parseInt(map.get(KEY_COMMISSION_BPS), DEFAULT_COMMISSION_BPS);
        int timeout = parseInt(map.get(KEY_OFFER_TIMEOUT_S), DEFAULT_OFFER_TIMEOUT_S);
        int ttl = parseInt(map.get(KEY_QUOTE_TTL_S), DEFAULT_QUOTE_TTL_S);
        List<String> prefixes = parsePrefixes(map.get(KEY_ALLOWED_PREFIXES));
        double percent = BigDecimal.valueOf(bps).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP).doubleValue();
        return new SettingsView(percent, timeout, ttl, prefixes);
    }

    private int parseInt(String json, int fallback) {
        if (json == null || json.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(json.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private List<String> parsePrefixes(String json) {
        if (json == null || json.isBlank()) {
            return PhoneNumber.DEFAULT_OPERATOR_PREFIX_LIST;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            return PhoneNumber.DEFAULT_OPERATOR_PREFIX_LIST;
        }
    }
}
