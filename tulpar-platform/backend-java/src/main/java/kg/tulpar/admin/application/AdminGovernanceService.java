package kg.tulpar.admin.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.admin.domain.SystemSettingsPort;
import kg.tulpar.admin.infrastructure.persistence.AuditLogEntity;
import kg.tulpar.admin.infrastructure.persistence.AuditLogJpaRepository;
import kg.tulpar.admin.infrastructure.persistence.StaffUserEntity;
import kg.tulpar.admin.infrastructure.persistence.StaffUserJpaRepository;
import kg.tulpar.admin.infrastructure.persistence.SystemSettingEntity;
import kg.tulpar.admin.infrastructure.persistence.SystemSettingJpaRepository;
import kg.tulpar.common.api.CursorCodec;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.TulparException;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.UserRole;
import kg.tulpar.identity.application.RefreshTokenService;
import kg.tulpar.identity.domain.AllowedPhonePrefixProvider;
import kg.tulpar.identity.domain.AuthTokenRevocationPort;
import kg.tulpar.identity.domain.UserQueryPort;
import kg.tulpar.identity.infrastructure.persistence.RefreshTokenEntity;
import kg.tulpar.payment.domain.CommissionRateProvider;
import kg.tulpar.pricing.domain.QuoteTtlProvider;
import kg.tulpar.trip.domain.DispatchSettingsPort;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@Primary
public class AdminGovernanceService implements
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
    private static final List<String> DEFAULT_PREFIXES = List.of(
            "220", "221", "222", "223", "224", "225", "226", "227",
            "500", "501", "502", "503", "504", "505", "507", "508", "509",
            "550", "551", "552", "553", "554", "555", "556", "557", "558", "559",
            "700", "701", "702", "703", "704", "705", "706", "707", "708", "709",
            "755",
            "770", "771", "772", "773", "774", "775", "776", "777", "778", "779",
            "990", "995", "997", "998", "999"
    );

    private final SystemSettingJpaRepository settingsRepo;
    private final StaffUserJpaRepository staffRepo;
    private final AuditLogJpaRepository auditLogRepo;
    private final UserQueryPort userQueryPort;
    private final AuthTokenRevocationPort tokenRevocationPort;
    private final RefreshTokenService refreshTokenService;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper;
    private final TimeProvider timeProvider;

    private final Cache<String, SettingsView> settingsCache = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(2))
            .maximumSize(4)
            .build();

    public AdminGovernanceService(
            SystemSettingJpaRepository settingsRepo,
            StaffUserJpaRepository staffRepo,
            AuditLogJpaRepository auditLogRepo,
            UserQueryPort userQueryPort,
            AuthTokenRevocationPort tokenRevocationPort,
            RefreshTokenService refreshTokenService,
            PasswordEncoder passwordEncoder,
            ObjectMapper objectMapper,
            TimeProvider timeProvider
    ) {
        this.settingsRepo = settingsRepo;
        this.staffRepo = staffRepo;
        this.auditLogRepo = auditLogRepo;
        this.userQueryPort = userQueryPort;
        this.tokenRevocationPort = tokenRevocationPort;
        this.refreshTokenService = refreshTokenService;
        this.passwordEncoder = passwordEncoder;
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
        if (commissionRatePercent != null) {
            if (commissionRatePercent < 0.0 || commissionRatePercent > 50.0) {
                throw new TulparException(ErrorCode.VALIDATION_ERROR, "commissionRatePercent must be in [0, 50].");
            }
            int bps = BigDecimal.valueOf(commissionRatePercent)
                    .multiply(BigDecimal.valueOf(100))
                    .setScale(0, RoundingMode.HALF_UP)
                    .intValueExact();
            saveSetting(KEY_COMMISSION_BPS, String.valueOf(bps), actorStaffId, now);
        }
        if (dispatchOfferTimeoutSeconds != null) {
            if (dispatchOfferTimeoutSeconds < 5 || dispatchOfferTimeoutSeconds > 120) {
                throw new TulparException(ErrorCode.VALIDATION_ERROR, "dispatchOfferTimeoutSeconds must be in [5, 120].");
            }
            saveSetting(KEY_OFFER_TIMEOUT_S, String.valueOf(dispatchOfferTimeoutSeconds), actorStaffId, now);
        }
        if (quoteTtlSeconds != null) {
            if (quoteTtlSeconds < 60 || quoteTtlSeconds > 1800) {
                throw new TulparException(ErrorCode.VALIDATION_ERROR, "quoteTtlSeconds must be in [60, 1800].");
            }
            saveSetting(KEY_QUOTE_TTL_S, String.valueOf(quoteTtlSeconds), actorStaffId, now);
        }
        if (allowedKgPhonePrefixes != null) {
            if (allowedKgPhonePrefixes.isEmpty()) {
                throw new TulparException(ErrorCode.VALIDATION_ERROR, "allowedKgPhonePrefixes must not be empty.");
            }
            for (String prefix : allowedKgPhonePrefixes) {
                if (prefix == null || !prefix.matches("^[0-9]{3}$")) {
                    throw new TulparException(ErrorCode.VALIDATION_ERROR, "Each prefix must be 3 digits.");
                }
            }
            try {
                saveSetting(KEY_ALLOWED_PREFIXES, objectMapper.writeValueAsString(allowedKgPhonePrefixes), actorStaffId, now);
            } catch (Exception ex) {
                throw new IllegalStateException("Failed to serialize prefixes", ex);
            }
        }
        settingsCache.invalidateAll();
        AuditContext.set(null, "Updated system settings", null);
        return getSettings();
    }

    @Transactional
    @AuditedAction(action = "BLOCK_USER", targetType = "USER")
    public void blockUser(UUID userId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Blocking reason is mandatory.");
        }
        userQueryPort.updateStatus(userId, AccountStatus.BLOCKED);
        tokenRevocationPort.revokeAllForUser(userId);
        AuditContext.set(userId, reason.trim(), null);
    }

    @Transactional
    @AuditedAction(action = "UNBLOCK_USER", targetType = "USER")
    public void unblockUser(UUID userId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Unblock reason is mandatory.");
        }
        userQueryPort.updateStatus(userId, AccountStatus.ACTIVE);
        AuditContext.set(userId, reason.trim(), null);
    }

    @Transactional(readOnly = true)
    public List<StaffSummary> listStaff() {
        return staffRepo.findAll().stream()
                .map(s -> new StaffSummary(s.getId(), s.getEmail(), s.getFullName(), s.getRole(), s.getStatus(), s.getCreatedAt()))
                .toList();
    }

    @Transactional
    @AuditedAction(action = "CREATE_STAFF", targetType = "STAFF")
    public StaffSummary createStaff(String email, String fullName, UserRole role, String temporaryPassword) {
        if (role == null || !role.isStaff()) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "Staff role must be ADMIN or MANAGER.",
                    List.of(new FieldValidationError("role", "VALIDATION_ERROR", "Must be ADMIN or MANAGER"))
            );
        }
        if (staffRepo.findByEmailIgnoreCase(email.trim()).isPresent()) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Staff account with this email already exists.");
        }
        Instant now = timeProvider.now();
        StaffUserEntity saved = staffRepo.save(new StaffUserEntity(
                email.trim().toLowerCase(),
                passwordEncoder.encode(temporaryPassword),
                fullName.trim(),
                role,
                now
        ));
        AuditContext.set(saved.getId(), "Created staff account " + saved.getRole(), null);
        return new StaffSummary(saved.getId(), saved.getEmail(), saved.getFullName(), saved.getRole(), saved.getStatus(), saved.getCreatedAt());
    }

    @Transactional
    @AuditedAction(action = "UPDATE_STAFF_STATUS", targetType = "STAFF")
    public StaffSummary updateStaffStatus(UUID actorStaffId, UUID targetStaffId, AccountStatus newStatus) {
        if (newStatus != AccountStatus.ACTIVE && newStatus != AccountStatus.SUSPENDED) {
            throw new TulparException(ErrorCode.VALIDATION_ERROR, "Staff status must be ACTIVE or SUSPENDED.");
        }
        if (actorStaffId.equals(targetStaffId) && newStatus == AccountStatus.SUSPENDED) {
            throw new TulparException(ErrorCode.FORBIDDEN, "Cannot suspend own active ADMIN account.");
        }
        StaffUserEntity staff = staffRepo.findById(targetStaffId)
                .orElseThrow(() -> new TulparException(ErrorCode.RESOURCE_NOT_FOUND, "Staff member not found."));
        staff.updateStatus(newStatus, timeProvider.now());
        staffRepo.save(staff);
        if (newStatus == AccountStatus.SUSPENDED) {
            refreshTokenService.revokeAll(RefreshTokenEntity.SubjectType.STAFF, targetStaffId);
        }
        AuditContext.set(targetStaffId, "Set staff status to " + newStatus, null);
        return new StaffSummary(staff.getId(), staff.getEmail(), staff.getFullName(), staff.getRole(), staff.getStatus(), staff.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public CursorPage<AuditLogView> listAuditLogs(
            UUID actorId,
            String action,
            String targetType,
            Instant from,
            Instant to,
            String cursor,
            Integer limit
    ) {
        int normalizedLimit = CursorCodec.normalizeLimit(limit);
        CursorCodec.CursorToken token = CursorCodec.decode(cursor);
        List<AuditLogEntity> rows = auditLogRepo.findWithFilters(
                actorId,
                action,
                targetType,
                from,
                to,
                token != null ? token.createdAt() : null,
                token != null ? token.id() : null,
                PageRequest.of(0, normalizedLimit + 1)
        );
        return CursorPage.of(
                rows.stream().map(a -> new AuditLogView(
                        a.getId(), a.getStaffId(), a.getAction(), a.getTargetType(),
                        a.getTargetId(), a.getReason(), a.getMetadata(), a.getRequestId(), a.getCreatedAt()
                )).toList(),
                normalizedLimit,
                row -> new CursorCodec.CursorToken(row.createdAt(), row.id())
        );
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
                .collect(java.util.stream.Collectors.toMap(SystemSettingEntity::getKey, SystemSettingEntity::getValueJson));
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
            return DEFAULT_PREFIXES;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception ex) {
            return DEFAULT_PREFIXES;
        }
    }

    public record StaffSummary(
            UUID id,
            String email,
            String fullName,
            UserRole role,
            AccountStatus status,
            Instant createdAt
    ) {
    }

    public record AuditLogView(
            UUID id,
            UUID staffId,
            String action,
            String targetType,
            UUID targetId,
            String reason,
            String metadata,
            UUID requestId,
            Instant createdAt
    ) {
    }
}
