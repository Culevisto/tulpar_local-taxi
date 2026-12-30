package kg.tulpar;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import kg.tulpar.common.domain.SystemTimeProvider;
import kg.tulpar.common.infrastructure.TulparProperties;
import kg.tulpar.identity.domain.OtpHasher;
import kg.tulpar.identity.infrastructure.security.JwtTokenService;
import kg.tulpar.notification.infrastructure.LoggingSmsGateway;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProdSafetyAndLogRedactionTest {

    @Test
    void loggingSmsGatewayFailsFastInProdAndAllowsDevTest() throws Exception {
        var devEnv = new MockEnvironment().withProperty("tulpar.sms.provider", "logging");
        devEnv.setActiveProfiles("dev");
        var devGateway = new LoggingSmsGateway(devEnv);
        var devMethod = devGateway.getClass().getDeclaredMethod("rejectInProduction");
        devMethod.setAccessible(true);
        assertThatCode(() -> devMethod.invoke(devGateway))
                .doesNotThrowAnyException();

        var prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        var prodGateway = new LoggingSmsGateway(prodEnv);
        var prodMethod = prodGateway.getClass().getDeclaredMethod("rejectInProduction");
        prodMethod.setAccessible(true);
        assertThatThrownBy(() -> {
            try {
                prodMethod.invoke(prodGateway);
            } catch (java.lang.reflect.InvocationTargetException ex) {
                throw ex.getCause();
            }
        }).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("prod");
    }

    @Test
    void structuredJsonLogsEmitCorrelationIdsAndMaskSensitiveValues() throws Exception {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream originalOut = System.out;
        LoggerContext ctx = new LoggerContext();
        ctx.setMDCAdapter(org.slf4j.MDC.getMDCAdapter());
        System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        try {
            ctx.putProperty("appName", "tulpar-backend");
            try (InputStream is = getClass().getClassLoader().getResourceAsStream("logback-spring.xml")) {
                assertThat(is).isNotNull();
                JoranConfigurator configurator = new JoranConfigurator();
                configurator.setContext(ctx);
                configurator.doConfigure(is);
            }

            MDC.put("traceId", "trace-123");
            MDC.put("requestId", "req-456");
            Logger testLogger = ctx.getLogger("kg.tulpar.security.AuditTest");
            testLogger.info(
                    "Auth failed Authorization: Bearer eyJhbGciOi.payload.sig otpCode=987654 refreshToken=rt_secret password=MySecret99");
        } finally {
            MDC.clear();
            ctx.stop();
            System.setOut(originalOut);
        }

        String logged = buffer.toString(StandardCharsets.UTF_8);
        String statuses = ctx.getStatusManager().getCopyOfStatusList().stream()
                .map(Object::toString)
                .collect(java.util.stream.Collectors.joining("\n"));
        assertThat(logged).withFailMessage("Empty/unexpected log output. Statuses:\n%s\nActual:\n%s", statuses, logged)
                .contains("\"traceId\":\"trace-123\"");
        assertThat(logged).contains("\"requestId\":\"req-456\"");
        assertThat(logged).contains("\"service\":\"tulpar-backend\"");
        assertThat(logged).contains("Bearer [REDACTED]");
        assertThat(logged).contains("[REDACTED]");
        assertThat(logged).doesNotContain("eyJhbGciOi.payload.sig");
        assertThat(logged).doesNotContain("987654");
        assertThat(logged).doesNotContain("rt_secret");
        assertThat(logged).doesNotContain("MySecret99");
    }

    @Test
    void prodProfileDisablesOpenApiDocsWhileDevEnablesThem() {
        YamlPropertiesFactoryBean baseAndProd = new YamlPropertiesFactoryBean();
        baseAndProd.setResources(
                new ClassPathResource("application.yml"),
                new ClassPathResource("application-prod.yml")
        );
        Properties prodProps = baseAndProd.getObject();
        assertThat(prodProps).isNotNull();
        assertThat(prodProps.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
        assertThat(prodProps.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");
        assertThat(prodProps.getProperty("server.forward-headers-strategy")).isEqualTo("framework");

        YamlPropertiesFactoryBean baseAndDev = new YamlPropertiesFactoryBean();
        baseAndDev.setResources(
                new ClassPathResource("application.yml"),
                new ClassPathResource("application-dev.yml")
        );
        Properties devProps = baseAndDev.getObject();
        assertThat(devProps).isNotNull();
        assertThat(devProps.getProperty("springdoc.api-docs.enabled")).isEqualTo("true");
        assertThat(devProps.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("true");
    }

    @Test
    void jwtAndOtpSecretsFailFastWithDevDefaultsInProd() throws Exception {
        var prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        var otpWithDevDefault = new OtpHasher(OtpHasher.DEV_FALLBACK_PEPPER, prodEnv);
        var otpGuard = otpWithDevDefault.getClass().getDeclaredMethod("rejectDefaultPepperInProduction");
        otpGuard.setAccessible(true);
        assertThatThrownBy(() -> {
            try {
                otpGuard.invoke(otpWithDevDefault);
            } catch (java.lang.reflect.InvocationTargetException ex) {
                throw ex.getCause();
            }
        }).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TULPAR_OTP_PEPPER");

        var otpWithStaticInProd = new OtpHasher("explicit-prod-pepper-min-32-bytes-ok", prodEnv, "123456");
        var otpStaticGuard = otpWithStaticInProd.getClass().getDeclaredMethod("rejectDefaultPepperInProduction");
        otpStaticGuard.setAccessible(true);
        assertThatThrownBy(() -> {
            try {
                otpStaticGuard.invoke(otpWithStaticInProd);
            } catch (java.lang.reflect.InvocationTargetException ex) {
                throw ex.getCause();
            }
        }).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TULPAR_DEV_STATIC_OTP");

        var devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        assertThat(new OtpHasher(OtpHasher.DEV_FALLBACK_PEPPER, devEnv, "123456").generateSixDigitCode())
                .isEqualTo("123456");
        assertThat(new OtpHasher("explicit-prod-pepper-min-32-bytes-ok", prodEnv, "").generateSixDigitCode())
                .matches("^[0-9]{6}$");

        var props = new TulparProperties(
                "http://localhost:8000", "https://tulpar.kg/track",
                new TulparProperties.SecurityProperties(
                        JwtTokenService.DEV_FALLBACK_JWT_SECRET, "", "", 900, 30, 15,
                        OtpHasher.DEV_FALLBACK_PEPPER, List.of("https://tulpar.kg"), List.of("https://crm.tulpar.kg")),
                new TulparProperties.SmsProperties("http"),
                new TulparProperties.GeoProperties("", "Tulpar")
        );
        var jwtWithDevDefault = new JwtTokenService(props, new SystemTimeProvider(), prodEnv);
        var jwtGuard = jwtWithDevDefault.getClass().getDeclaredMethod("rejectDevSecretsInProduction");
        jwtGuard.setAccessible(true);
        assertThatThrownBy(() -> {
            try {
                jwtGuard.invoke(jwtWithDevDefault);
            } catch (java.lang.reflect.InvocationTargetException ex) {
                throw ex.getCause();
            }
        }).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TULPAR_JWT_SECRET");
    }
}
