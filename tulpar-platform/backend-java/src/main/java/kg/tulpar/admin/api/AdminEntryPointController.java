package kg.tulpar.admin.api;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/entry-points")
@PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
public class AdminEntryPointController {

    public record EntryPointRequest(
            @NotBlank @Size(max = 160) String nameEn,
            @NotBlank @Size(max = 160) String nameKy,
            @NotBlank @Size(max = 240) String address,
            @NotNull Double lat,
            @NotNull Double lng,
            @Size(max = 32) String barrierCode,
            String driverInstructionsEn,
            String driverInstructionsKy
    ) {
    }

    private final EntryPointQueryPort entryPointPort;

    public AdminEntryPointController(EntryPointQueryPort entryPointPort) {
        this.entryPointPort = entryPointPort;
    }

    @GetMapping
    public CursorPage<EntryPointQueryPort.EntryPointSnapshot> list(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return entryPointPort.listAdminEntryPoints(search, cursor, limit);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @AuditedAction(action = "CREATE_ENTRY_POINT", targetType = "ENTRY_POINT")
    public EntryPointQueryPort.EntryPointSnapshot create(@Valid @RequestBody EntryPointRequest request) {
        EntryPointQueryPort.EntryPointSnapshot created = entryPointPort.createEntryPoint(
                new EntryPointQueryPort.EntryPointUpsertCommand(
                        request.nameEn(), request.nameKy(), request.address(),
                        request.lat(), request.lng(), request.barrierCode(),
                        request.driverInstructionsEn(), request.driverInstructionsKy()
                )
        );
        AuditContext.set(created.id(), "Created EntryPoint " + created.nameEn(), null);
        return created;
    }

    @PatchMapping("/{id}")
    @AuditedAction(action = "UPDATE_ENTRY_POINT", targetType = "ENTRY_POINT")
    public EntryPointQueryPort.EntryPointSnapshot update(
            @PathVariable UUID id,
            @Valid @RequestBody EntryPointRequest request
    ) {
        EntryPointQueryPort.EntryPointSnapshot updated = entryPointPort.updateEntryPoint(
                id,
                new EntryPointQueryPort.EntryPointUpsertCommand(
                        request.nameEn(), request.nameKy(), request.address(),
                        request.lat(), request.lng(), request.barrierCode(),
                        request.driverInstructionsEn(), request.driverInstructionsKy()
                )
        );
        AuditContext.set(id, "Updated EntryPoint " + updated.nameEn(), null);
        return updated;
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @AuditedAction(action = "DELETE_ENTRY_POINT", targetType = "ENTRY_POINT")
    public void delete(@PathVariable UUID id) {
        entryPointPort.softDeleteEntryPoint(id);
        AuditContext.set(id, "Soft-deleted EntryPoint", null);
    }
}
