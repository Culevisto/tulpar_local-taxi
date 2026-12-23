package kg.tulpar.common.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PhoneNumberTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "+996700123456",
            "996700123456",
            "0700123456",
            "0700 12-34-56",
            "+996 (700) 12-34-56"
    })
    void normalizesSupportedKyrgyzFormatsToE164(String raw) {
        PhoneNumber normalized = PhoneNumber.normalize(raw);
        assertThat(normalized.e164()).isEqualTo("+996700123456");
        assertThat(normalized.operatorPrefix()).isEqualTo("700");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "12345", "+77001234567", "070012345", "+99670012345a"})
    void rejectsInvalidNumbersWithInvalidKgPhoneError(String raw) {
        assertThatThrownBy(() -> PhoneNumber.normalize(raw))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_KG_PHONE);
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> PhoneNumber.normalize(null))
                .isInstanceOf(TulparException.class);
    }
}
