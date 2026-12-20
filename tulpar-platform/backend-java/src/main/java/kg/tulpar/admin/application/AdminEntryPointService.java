package kg.tulpar.admin.application;

import kg.tulpar.admin.domain.AuditContext;
import kg.tulpar.admin.domain.AuditedAction;
import kg.tulpar.common.api.CursorPage;
import kg.tulpar.geo.domain.EntryPointAdminPort;
import kg.tulpar.geo.domain.EntryPointQueryPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class AdminEntryPointService {

    private final EntryPointAdminPort entryPointAdminPort;

    public AdminEntryPointService(EntryPointAdminPort entryPointAdminPort) {
        this.entryPointAdminPort = entryPointAdminPort;
    }

    @Transactional(readOnly = true)
    public CursorPage<EntryPointQueryPort.EntryPointSnapshot> listAdminEntryPoints(
            String search, String cursor, Integer limit
    ) {
        return entryPointAdminPort.listAdminEntryPoints(search, cursor, limit);
    }

    @Transactional
    @AuditedAction(action = "CREATE_ENTRY_POINT", targetType = "ENTRY_POINT")
    public EntryPointQueryPort.EntryPointSnapshot createEntryPoint(
            EntryPointAdminPort.EntryPointUpsertCommand command
    ) {
        var created = entryPointAdminPort.createEntryPoint(command);
        AuditContext.set(created.id(), "Created EntryPoint " + created.nameEn(), null);
        return created;
    }

    @Transactional
    @AuditedAction(action = "UPDATE_ENTRY_POINT", targetType = "ENTRY_POINT")
    public EntryPointQueryPort.EntryPointSnapshot updateEntryPoint(
            UUID id, EntryPointAdminPort.EntryPointUpsertCommand command
    ) {
        AuditContext.set(id, "Updated EntryPoint " + command.nameEn(), null);
        return entryPointAdminPort.updateEntryPoint(id, command);
    }

    @Transactional
    @AuditedAction(action = "DELETE_ENTRY_POINT", targetType = "ENTRY_POINT")
    public void softDeleteEntryPoint(UUID id) {
        entryPointAdminPort.softDeleteEntryPoint(id);
        AuditContext.set(id, "Soft-deleted EntryPoint", null);
    }
}
