package kg.tulpar.common.domain.enums;

public enum TripStatus {
    CREATED,
    SEARCHING_DRIVER,
    DRIVER_ASSIGNED,
    DRIVER_EN_ROUTE,
    DRIVER_ARRIVED,
    IN_PROGRESS,
    COMPLETED,
    CANCELLED,
    NO_DRIVER_FOUND;

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED || this == NO_DRIVER_FOUND;
    }

    public boolean isPhoneVisible() {
        return this == DRIVER_ASSIGNED
                || this == DRIVER_EN_ROUTE
                || this == DRIVER_ARRIVED
                || this == IN_PROGRESS;
    }
}
