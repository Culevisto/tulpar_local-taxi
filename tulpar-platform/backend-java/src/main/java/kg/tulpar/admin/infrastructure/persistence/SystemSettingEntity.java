package kg.tulpar.admin.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "system_settings")
public class SystemSettingEntity {

    @Id
    @Column(length = 64)
    private String key;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "value_json", nullable = false, columnDefinition = "jsonb")
    private String valueJson;

    @Column(name = "updated_by_staff_id")
    private UUID updatedByStaffId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected SystemSettingEntity() {
    }

    public SystemSettingEntity(String key, String valueJson, UUID updatedByStaffId, Instant updatedAt) {
        this.key = key;
        this.valueJson = valueJson;
        this.updatedByStaffId = updatedByStaffId;
        this.updatedAt = updatedAt;
    }

    public String getKey() {
        return key;
    }

    public String getValueJson() {
        return valueJson;
    }

    public void updateValue(String valueJson, UUID staffId, Instant now) {
        this.valueJson = valueJson;
        this.updatedByStaffId = staffId;
        this.updatedAt = now;
    }
}
