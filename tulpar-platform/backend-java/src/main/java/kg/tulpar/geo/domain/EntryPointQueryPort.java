package kg.tulpar.geo.domain;

import kg.tulpar.common.api.CursorPage;
import kg.tulpar.common.domain.GeoPoint;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EntryPointQueryPort {

    record NearbyEntryPoint(
            UUID id,
            String name,
            String address,
            double lat,
            double lng,
            String barrierCode,
            String driverInstructions,
            int distanceMeters
    ) {
    }

    record EntryPointSnapshot(
            UUID id,
            String nameEn,
            String nameKy,
            String address,
            double lat,
            double lng,
            String barrierCode,
            String driverInstructionsEn,
            String driverInstructionsKy,
            Instant createdAt
    ) {
        public String localizedName(String lang) {
            return "ky".equalsIgnoreCase(lang) ? nameKy : nameEn;
        }

        public String localizedInstructions(String lang) {
            return "ky".equalsIgnoreCase(lang) ? driverInstructionsKy : driverInstructionsEn;
        }
    }

    record EntryPointUpsertCommand(
            String nameEn,
            String nameKy,
            String address,
            double lat,
            double lng,
            String barrierCode,
            String driverInstructionsEn,
            String driverInstructionsKy
    ) {
    }

    List<NearbyEntryPoint> findNearby(GeoPoint point, int radiusMeters, String lang);

    List<EntryPointSnapshot> findMatchingByQuery(String query, int limit);

    Optional<EntryPointSnapshot> findActiveById(UUID entryPointId);

    CursorPage<EntryPointSnapshot> listAdminEntryPoints(String search, String cursor, Integer limit);

    EntryPointSnapshot createEntryPoint(EntryPointUpsertCommand command);

    EntryPointSnapshot updateEntryPoint(UUID id, EntryPointUpsertCommand command);

    void softDeleteEntryPoint(UUID id);
}
