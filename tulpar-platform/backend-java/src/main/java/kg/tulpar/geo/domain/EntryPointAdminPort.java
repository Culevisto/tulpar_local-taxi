package kg.tulpar.geo.domain;

import kg.tulpar.common.api.CursorPage;

import java.util.UUID;

/**
 * Write and CRM listing port for micro-address {@code entry_points} (segregated from {@link EntryPointQueryPort}).
 */
public interface EntryPointAdminPort {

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

    CursorPage<EntryPointQueryPort.EntryPointSnapshot> listAdminEntryPoints(String search, String cursor, Integer limit);

    EntryPointQueryPort.EntryPointSnapshot createEntryPoint(EntryPointUpsertCommand command);

    EntryPointQueryPort.EntryPointSnapshot updateEntryPoint(UUID id, EntryPointUpsertCommand command);

    void softDeleteEntryPoint(UUID id);
}
