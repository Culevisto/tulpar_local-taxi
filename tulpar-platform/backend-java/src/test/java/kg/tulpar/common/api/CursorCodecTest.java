package kg.tulpar.common.api;

import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.TulparException;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CursorCodecTest {

    @Test
    void roundTripsCursorToken() {
        Instant createdAt = Instant.parse("2026-12-18T14:00:00Z");
        UUID id = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

        String encoded = CursorCodec.encode(new CursorCodec.CursorToken(createdAt, id));
        CursorCodec.CursorToken decoded = CursorCodec.decode(encoded);

        assertThat(decoded).isEqualTo(new CursorCodec.CursorToken(createdAt, id));
    }

    @Test
    void normalizesLimitAndRejectsInvalidCursor() {
        assertThat(CursorCodec.normalizeLimit(null)).isEqualTo(20);
        assertThat(CursorCodec.normalizeLimit(50)).isEqualTo(50);

        assertThatThrownBy(() -> CursorCodec.normalizeLimit(101))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        assertThatThrownBy(() -> CursorCodec.decode("not-valid-base64-json"))
                .isInstanceOf(TulparException.class)
                .extracting(ex -> ((TulparException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }
}
