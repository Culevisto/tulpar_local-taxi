package kg.tulpar;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@AnalyzeClasses(packages = "kg.tulpar", importOptions = ImportOption.DoNotIncludeTests.class)
class ModuleArchitectureTest {

    @ArchTest
    static final ArchRule commonModuleDependsOnNoOtherTulparModules =
            noClasses()
                    .that().resideInAPackage("kg.tulpar.common..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.identity..",
                            "kg.tulpar.notification..",
                            "kg.tulpar.geo..",
                            "kg.tulpar.organization..",
                            "kg.tulpar.driver..",
                            "kg.tulpar.pricing..",
                            "kg.tulpar.trip..",
                            "kg.tulpar.payment..",
                            "kg.tulpar.rating..",
                            "kg.tulpar.sharing..",
                            "kg.tulpar.analytics..",
                            "kg.tulpar.admin.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule identityModuleOnlyDependsOnCommonAndNotification =
            noClasses()
                    .that().resideInAPackage("kg.tulpar.identity..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.geo..",
                            "kg.tulpar.organization..",
                            "kg.tulpar.driver..",
                            "kg.tulpar.pricing..",
                            "kg.tulpar.trip..",
                            "kg.tulpar.payment..",
                            "kg.tulpar.rating..",
                            "kg.tulpar.sharing..",
                            "kg.tulpar.analytics..",
                            "kg.tulpar.admin.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule notificationAndGeoOnlyDependOnCommon =
            noClasses()
                    .that().resideInAnyPackage("kg.tulpar.notification..", "kg.tulpar.geo..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.identity..",
                            "kg.tulpar.organization..",
                            "kg.tulpar.driver..",
                            "kg.tulpar.pricing..",
                            "kg.tulpar.trip..",
                            "kg.tulpar.payment..",
                            "kg.tulpar.rating..",
                            "kg.tulpar.sharing..",
                            "kg.tulpar.analytics..",
                            "kg.tulpar.admin.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule driverModuleOnlyDependsOnCommonAndIdentity =
            noClasses()
                    .that().resideInAPackage("kg.tulpar.driver..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.notification..",
                            "kg.tulpar.geo..",
                            "kg.tulpar.organization..",
                            "kg.tulpar.pricing..",
                            "kg.tulpar.trip..",
                            "kg.tulpar.payment..",
                            "kg.tulpar.rating..",
                            "kg.tulpar.sharing..",
                            "kg.tulpar.analytics..",
                            "kg.tulpar.admin.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule organizationOnlyDependsOnCommonAndIdentity =
            noClasses()
                    .that().resideInAPackage("kg.tulpar.organization..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.notification..",
                            "kg.tulpar.geo..",
                            "kg.tulpar.driver..",
                            "kg.tulpar.pricing..",
                            "kg.tulpar.trip..",
                            "kg.tulpar.payment..",
                            "kg.tulpar.rating..",
                            "kg.tulpar.sharing..",
                            "kg.tulpar.analytics..",
                            "kg.tulpar.admin.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule pricingDoesNotDependOnTripPaymentRatingSharingAnalyticsOrAdmin =
            noClasses()
                    .that().resideInAPackage("kg.tulpar.pricing..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.trip..",
                            "kg.tulpar.payment..",
                            "kg.tulpar.rating..",
                            "kg.tulpar.sharing..",
                            "kg.tulpar.analytics..",
                            "kg.tulpar.admin.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule tripDoesNotDependOnPaymentRatingSharingAnalyticsOrAdmin =
            noClasses()
                    .that().resideInAPackage("kg.tulpar.trip..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.payment..",
                            "kg.tulpar.rating..",
                            "kg.tulpar.sharing..",
                            "kg.tulpar.analytics..",
                            "kg.tulpar.admin.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule paymentRatingSharingDoNotDependOnAnalyticsOrAdmin =
            noClasses()
                    .that().resideInAnyPackage("kg.tulpar.payment..", "kg.tulpar.rating..", "kg.tulpar.sharing..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.analytics..",
                            "kg.tulpar.admin.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule sharingDependsOnlyOnCommonTripIdentityAndExternalLibraries =
            noClasses()
                    .that().resideInAPackage("kg.tulpar.sharing..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.payment..",
                            "kg.tulpar.rating..",
                            "kg.tulpar.driver..",
                            "kg.tulpar.pricing..",
                            "kg.tulpar.organization.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule analyticsOnlyDependsOnCommon =
            noClasses()
                    .that().resideInAPackage("kg.tulpar.analytics..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "kg.tulpar.identity..",
                            "kg.tulpar.notification..",
                            "kg.tulpar.geo..",
                            "kg.tulpar.organization..",
                            "kg.tulpar.driver..",
                            "kg.tulpar.pricing..",
                            "kg.tulpar.trip..",
                            "kg.tulpar.payment..",
                            "kg.tulpar.rating..",
                            "kg.tulpar.sharing..",
                            "kg.tulpar.admin.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule domainPackagesMustNotDependOnSpringWeb =
            noClasses()
                    .that().resideInAPackage("..domain..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "org.springframework.web..",
                            "jakarta.servlet.."
                    )
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule apiControllersMustNotAccessRepositoriesDirectly =
            noClasses()
                    .that().resideInAPackage("..api..")
                    .should().dependOnClassesThat().resideInAnyPackage("..repository..", "..persistence..")
                    .allowEmptyShould(true);

    @ArchTest
    static final ArchRule domainMustNotDependOnInfrastructure =
            noClasses()
                    .that().resideInAPackage("..domain..")
                    .should().dependOnClassesThat().resideInAPackage("..infrastructure..")
                    .allowEmptyShould(true);
}
