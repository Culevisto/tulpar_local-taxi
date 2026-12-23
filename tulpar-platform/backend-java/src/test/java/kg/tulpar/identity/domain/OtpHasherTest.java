package kg.tulpar.identity.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OtpHasherTest {

    private final OtpHasher hasher = new OtpHasher("test-otp-pepper-123");

    @Test
    void generatesSixDigitCodeAndVerifiesHmacHash() {
        String code = hasher.generateSixDigitCode();
        assertThat(code).matches("^[0-9]{6}$");

        String hash = hasher.hash("+996700123456", code);
        assertThat(hash).doesNotContain(code);
        assertThat(hasher.matches("+996700123456", code, hash)).isTrue();
        assertThat(hasher.matches("+996700123456", "000000".equals(code) ? "111111" : "000000", hash)).isFalse();
        assertThat(hasher.matches("+996555123456", code, hash)).isFalse();
    }
}
