package kg.tulpar.driver.domain;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.DriverVerification;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DriverAdminPort {

    record DriverAdminSummary(
            UUID driverId,
            String phone,
            String firstName,
            String lastName,
            AccountStatus accountStatus,
            DriverVerification verificationStatus,
            boolean online,
            boolean womenVerified,
            double ratingAverage,
            int ratingCount,
            DriverDispatchQueryPort.VehicleSnapshot vehicle,
            Instant createdAt
    ) {
    }

    record DriverAdminDetail(
            UUID driverId,
            String phone,
            String firstName,
            String lastName,
            AccountStatus accountStatus,
            DriverVerification verificationStatus,
            String rejectionReason,
            boolean online,
            boolean womenVerified,
            String licenseNumber,
            double ratingAverage,
            int ratingCount,
            long commissionBalanceMinorUnits,
            String currency,
            DriverDispatchQueryPort.VehicleSnapshot vehicle,
            List<DriverFinanceLookupPort.LedgerEntryPreview> recentLedgerEntries,
            Instant createdAt
    ) {
    }

    CursorPage<DriverAdminSummary> listDrivers(
            DriverVerification status,
            Boolean womenVerified,
            String search,
            String cursor,
            Integer limit
    );

    DriverAdminDetail getDriverDetail(UUID driverId);

    DriverAdminDetail verifyDriver(UUID driverId, boolean approveVehicle, Boolean womenVerified, String note);

    DriverAdminDetail rejectDriver(UUID driverId, String reason);

    DriverAdminDetail suspendDriver(UUID driverId, String reason);

    DriverAdminDetail setWomenVerified(UUID driverId, boolean womenVerified, String reason);
}
