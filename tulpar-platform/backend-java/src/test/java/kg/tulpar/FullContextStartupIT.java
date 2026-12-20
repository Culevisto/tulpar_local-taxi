package kg.tulpar;

import kg.tulpar.admin.api.AdminAnalyticsController;
import kg.tulpar.admin.api.AdminComplaintController;
import kg.tulpar.admin.api.AdminDriverController;
import kg.tulpar.admin.api.AdminEntryPointController;
import kg.tulpar.admin.api.AdminGovernanceController;
import kg.tulpar.admin.api.AdminOrganizationController;
import kg.tulpar.admin.api.AdminTripController;
import kg.tulpar.admin.application.SystemSettingsService;
import kg.tulpar.admin.domain.SystemSettingsPort;
import kg.tulpar.payment.api.DriverLedgerController;
import kg.tulpar.payment.api.PaymentController;
import kg.tulpar.trip.api.TripController;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Tag("integration")
class FullContextStartupIT extends AbstractPostgisIT {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private SystemSettingsService systemSettingsService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void fullSpringApplicationBootsCleanlyWithoutCircularDependenciesAndProtectsSettingsCacheOnRollback() {
        assertThat(context.getBean(TripController.class)).isNotNull();
        assertThat(context.getBean(PaymentController.class)).isNotNull();
        assertThat(context.getBean(DriverLedgerController.class)).isNotNull();
        assertThat(context.getBean(AdminTripController.class)).isNotNull();
        assertThat(context.getBean(AdminDriverController.class)).isNotNull();
        assertThat(context.getBean(AdminOrganizationController.class)).isNotNull();
        assertThat(context.getBean(AdminEntryPointController.class)).isNotNull();
        assertThat(context.getBean(AdminComplaintController.class)).isNotNull();
        assertThat(context.getBean(AdminGovernanceController.class)).isNotNull();
        assertThat(context.getBean(AdminAnalyticsController.class)).isNotNull();

        SystemSettingsPort.SettingsView initial = systemSettingsService.getSettings();
        assertThat(initial.commissionRatePercent()).isGreaterThanOrEqualTo(0.0);

        transactionTemplate.executeWithoutResult(status -> {
            systemSettingsService.updateSettings(null, null, null, 90, List.of("700"));
            status.setRollbackOnly();
        });

        SystemSettingsPort.SettingsView afterRollback = systemSettingsService.getSettings();
        assertThat(afterRollback.quoteTtlSeconds()).isEqualTo(initial.quoteTtlSeconds());
    }
}
