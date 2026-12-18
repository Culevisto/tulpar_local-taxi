package kg.tulpar.common.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import kg.tulpar.common.domain.ErrorCode;
import kg.tulpar.common.domain.FieldValidationError;
import kg.tulpar.common.domain.TulparException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Encodes and decodes opaque base64 keyset pagination cursors: {"createdAt":"...","id":"..."}.
 */
public final class CursorCodec {

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public record CursorToken(Instant createdAt, UUID id) {
    }

    private CursorCodec() {
    }

    public static int normalizeLimit(Integer requestedLimit) {
        if (requestedLimit == null) {
            return DEFAULT_LIMIT;
        }
        if (requestedLimit < 1 || requestedLimit > MAX_LIMIT) {
            throw new TulparException(
                    ErrorCode.VALIDATION_ERROR,
                    "limit must be between 1 and " + MAX_LIMIT + ".",
                    List.of(new FieldValidationError("limit", "OUT_OF_RANGE", "Must be between 1 and 100"))
            );
        }
        return requestedLimit;
    }

    public static String encode(CursorToken token) {
        String json = "{\"createdAt\":\"" + token.createdAt().toString()
                + "\",\"id\":\"" + token.id().toString() + "\"}";
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    public static CursorToken decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(cursor);
            JsonNode node = MAPPER.readTree(decoded);
            String createdAtRaw = node.path("createdAt").asText(null);
            String idRaw = node.path("id").asText(null);
            if (createdAtRaw == null || idRaw == null) {
                throw invalidCursor();
            }
            return new CursorToken(Instant.parse(createdAtRaw), UUID.fromString(idRaw));
        } catch (TulparException ex) {
            throw ex;
        } catch (Exception ex) {
            throw invalidCursor();
        }
    }

    private static TulparException invalidCursor() {
        return new TulparException(
                ErrorCode.VALIDATION_ERROR,
                "Invalid pagination cursor.",
                List.of(new FieldValidationError("cursor", "INVALID_CURSOR", "Malformed cursor"))
        );
    }
}
