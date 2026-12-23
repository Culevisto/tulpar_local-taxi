package kg.tulpar.admin.application;

import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.enums.DriverVerification;
import kg.tulpar.driver.domain.DriverAdminPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class AdminDriverModerationService {

    private final DriverAdminPort driverAdminPort;

    public AdminDriverModerationService(DriverAdminPort driverAdminPort) {
        this.driverAdminPort = driverAdminPort;
    }

    @Transactional(readOnly = true)
    public CursorPage<DriverAdminPort.DriverAdminSummary> listDrivers(
            DriverVerification status, Boolean womenVerified, String search, String cursor, Integer limit
    ) {
        return driverAdminPort.listDrivers(status, womenVerified, search, cursor, limit);
    }

    @Transactional(readOnly = true)
    public DriverAdminPort.DriverAdminDetail getDriverDetail(UUID driverId) {
        return driverAdminPort.getDriverDetail(driverId);
    }

    @Transactional
    @AuditedAction(action = "VERIFY_DRIVER", targetType = "DRIVER")
    public DriverAdminPort.DriverAdminDetail verifyDriver(
            UUID driverId, boolean approveVehicle, Boolean womenVerified, String note
    ) {
        AuditContext.set(driverId, note, null);
        return driverAdminPort.verifyDriver(driverId, approveVehicle, womenVerified, note);
    }

    @Transactional
    @AuditedAction(action = "REJECT_DRIVER", targetType = "DRIVER")
    public DriverAdminPort.DriverAdminDetail rejectDriver(UUID driverId, String reason) {
        AuditContext.set(driverId, reason, null);
        return driverAdminPort.rejectDriver(driverId, reason);
    }

    @Transactional
    @AuditedAction(action = "SUSPEND_DRIVER", targetType = "DRIVER")
    public DriverAdminPort.DriverAdminDetail suspendDriver(UUID driverId, String reason) {
        AuditContext.set(driverId, reason, null);
        return driverAdminPort.suspendDriver(driverId, reason);
    }

    @Transactional
    @AuditedAction(action = "SET_WOMEN_VERIFIED", targetType = "DRIVER")
    public DriverAdminPort.DriverAdminDetail setWomenVerified(
            UUID driverId, boolean womenVerified, String reason
    ) {
        AuditContext.set(driverId, reason, "{\"womenVerified\":" + womenVerified + "}");
        return driverAdminPort.setWomenVerified(driverId, womenVerified, reason);
    }
}
