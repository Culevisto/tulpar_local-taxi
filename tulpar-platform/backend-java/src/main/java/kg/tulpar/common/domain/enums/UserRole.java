package kg.tulpar.common.domain.enums;

public enum UserRole {
    COMMUTER,
    DRIVER,
    MANAGER,
    ADMIN;

    public boolean isStaff() {
        return this == MANAGER || this == ADMIN;
    }

    public boolean isConsumerOrDriver() {
        return this == COMMUTER || this == DRIVER;
    }
}
