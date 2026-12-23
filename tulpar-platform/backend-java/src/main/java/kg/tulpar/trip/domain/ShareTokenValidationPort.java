package kg.tulpar.trip.domain;

import java.util.Optional;
import java.util.UUID;

public interface ShareTokenValidationPort {

    Optional<UUID> resolveActiveTripId(String rawShareToken);
}
