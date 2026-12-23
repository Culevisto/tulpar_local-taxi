package kg.tulpar;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameter;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;
import kg.tulpar.common.domain.Money;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Repository;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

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

    @ArchTest
    static final ArchRule noFieldAutowiredInjection =
            noFields()
                    .should().beAnnotatedWith(Autowired.class);

    @ArchTest
    static final ArchRule moneyMustUseIntegerMinorUnitsNotFloatingPoint =
            fields()
                    .that().areDeclaredIn(Money.class)
                    .and().areNotStatic()
                    .should().notHaveRawType(double.class)
                    .andShould().notHaveRawType(float.class);

    @ArchTest
    static final ArchRule noHaversineTrigonometryInProductionModules =
            noClasses()
                    .that().resideInAnyPackage(
                            "kg.tulpar.geo..",
                            "kg.tulpar.driver..",
                            "kg.tulpar.trip..",
                            "kg.tulpar.pricing..",
                            "kg.tulpar.analytics.."
                    )
                    .should().callMethod(Math.class, "sin", double.class)
                    .orShould().callMethod(Math.class, "cos", double.class)
                    .orShould().callMethod(Math.class, "atan2", double.class, double.class);

    @ArchTest
    static final ArchRule moduleSlicesShouldBeFreeOfCycles =
            SlicesRuleDefinition.slices()
                    .matching("kg.tulpar.(*)..")
                    .should().beFreeOfCycles();

    @ArchTest
    static void springBeanConstructorGraphMustBeFreeOfCycles(JavaClasses classes) {
        Map<String, JavaClass> beans = new HashMap<>();
        Map<String, List<JavaClass>> interfaceImpls = new HashMap<>();

        for (JavaClass cls : classes) {
            if (!isSpringBeanClass(cls)) {
                continue;
            }
            beans.put(cls.getName(), cls);
            for (JavaClass iface : cls.getAllRawInterfaces()) {
                if (iface.getPackageName().startsWith("kg.tulpar.")) {
                    interfaceImpls.computeIfAbsent(iface.getName(), k -> new ArrayList<>()).add(cls);
                }
            }
        }

        Map<String, Set<String>> edges = new HashMap<>();
        for (JavaClass bean : beans.values()) {
            Set<String> deps = new LinkedHashSet<>();
            JavaConstructor ctor = selectConstructor(bean);
            if (ctor != null) {
                for (JavaParameter param : ctor.getParameters()) {
                    resolveDependencyBeans(param.getType(), beans, interfaceImpls, deps);
                }
            }
            deps.remove(bean.getName());
            edges.put(bean.getName(), deps);
        }

        List<String> cycles = findCycles(edges);
        if (!cycles.isEmpty()) {
            throw new AssertionError("Spring bean dependency cycle(s) detected:\n" + String.join("\n", cycles));
        }
    }

    private static boolean isSpringBeanClass(JavaClass cls) {
        if (cls.isInterface() || cls.getModifiers().contains(JavaModifier.ABSTRACT)) {
            return false;
        }
        return cls.isMetaAnnotatedWith(Component.class)
                || cls.isMetaAnnotatedWith(Service.class)
                || cls.isMetaAnnotatedWith(Repository.class)
                || cls.isMetaAnnotatedWith(Controller.class)
                || cls.isMetaAnnotatedWith(RestController.class)
                || cls.isMetaAnnotatedWith(Configuration.class)
                || cls.isAnnotatedWith("org.aspectj.lang.annotation.Aspect");
    }

    private static JavaConstructor selectConstructor(JavaClass bean) {
        List<JavaConstructor> ctors = new ArrayList<>(bean.getConstructors());
        for (JavaConstructor ctor : ctors) {
            if (ctor.isAnnotatedWith(Autowired.class)) {
                return ctor;
            }
        }
        if (ctors.size() == 1) {
            return ctors.getFirst();
        }
        return ctors.stream()
                .filter(c -> c.getModifiers().contains(JavaModifier.PUBLIC))
                .max(Comparator.comparingInt(c -> c.getParameters().size()))
                .orElse(null);
    }

    private static void resolveDependencyBeans(
            JavaType type,
            Map<String, JavaClass> beans,
            Map<String, List<JavaClass>> interfaceImpls,
            Set<String> deps
    ) {
        String rawName = type.toErasure().getName();
        if (beans.containsKey(rawName)) {
            deps.add(rawName);
            return;
        }
        List<JavaClass> impls = interfaceImpls.get(rawName);
        if (impls != null && !impls.isEmpty()) {
            List<JavaClass> primary = impls.stream()
                    .filter(c -> c.isAnnotatedWith(Primary.class))
                    .toList();
            List<JavaClass> target = primary.isEmpty() ? impls : primary;
            for (JavaClass impl : target) {
                deps.add(impl.getName());
            }
            return;
        }
        if (type instanceof JavaParameterizedType parameterized) {
            for (JavaType arg : parameterized.getActualTypeArguments()) {
                resolveDependencyBeans(arg, beans, interfaceImpls, deps);
            }
        }
    }

    private static List<String> findCycles(Map<String, Set<String>> edges) {
        Map<String, Integer> color = new HashMap<>(); // 0=unvisited, 1=visiting, 2=visited
        Deque<String> path = new ArrayDeque<>();
        List<String> cycles = new ArrayList<>();
        Set<String> sortedNodes = new LinkedHashSet<>(edges.keySet().stream().sorted().toList());
        for (String node : sortedNodes) {
            if (color.getOrDefault(node, 0) == 0) {
                dfs(node, edges, color, path, cycles);
            }
        }
        return cycles;
    }

    private static void dfs(
            String node,
            Map<String, Set<String>> edges,
            Map<String, Integer> color,
            Deque<String> path,
            List<String> cycles
    ) {
        color.put(node, 1);
        path.addLast(node);
        List<String> neighbors = edges.getOrDefault(node, Set.of()).stream().sorted().toList();
        for (String next : neighbors) {
            int c = color.getOrDefault(next, 0);
            if (c == 1) {
                List<String> cycle = new ArrayList<>();
                boolean capture = false;
                for (String p : path) {
                    if (p.equals(next)) {
                        capture = true;
                    }
                    if (capture) {
                        cycle.add(simpleName(p));
                    }
                }
                cycle.add(simpleName(next));
                cycles.add(String.join(" -> ", cycle));
            } else if (c == 0) {
                dfs(next, edges, color, path, cycles);
            }
        }
        path.removeLast();
        color.put(node, 2);
    }

    private static String simpleName(String fqn) {
        int idx = fqn.lastIndexOf('.');
        return idx >= 0 ? fqn.substring(idx + 1) : fqn;
    }
}
