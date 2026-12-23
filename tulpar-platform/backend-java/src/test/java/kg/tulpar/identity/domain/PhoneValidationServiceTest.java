package kg.tulpar.identity.domain;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PhoneValidationServiceTest {

    private final PhoneValidationService service = new PhoneValidationService(
            () -> Set.of("220", "503", "555", "700", "777", "999")
    );

    @Test
    void acceptsValidBeelineOAndMegaFormats() {
        assertThat(service.normalizeAndValidate("0700 12-34-56").e164()).isEqualTo("+996700123456");
        assertThat(service.normalizeAndValidate("996220123456").e164()).isEqualTo("+996220123456");
        assertThat(service.normalizeAndValidate("+996503112233").e164()).isEqualTo("+996503112233");
        assertThat(service.normalizeAndValidate("0999 00 11 22").e164()).isEqualTo("+996999001122");
    }

    @Test
    void rejectsDisallowedPrefixOrInvalidLibPhoneNumber() {
        assertThatThrownBy(() -> service.normalizeAndValidate("+996880123456"))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_KG_PHONE);
    }
}
