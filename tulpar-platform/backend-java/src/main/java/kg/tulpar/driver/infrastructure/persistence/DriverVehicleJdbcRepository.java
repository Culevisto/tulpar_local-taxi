package kg.tulpar.driver.infrastructure.persistence;

import kg.tulpar.common.domain.TimeProvider;
import kg.tulpar.common.domain.enums.CarClass;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

@Repository
public class DriverVehicleJdbcRepository {

    private final JdbcClient jdbcClient;
    private final TimeProvider timeProvider;

    public DriverVehicleJdbcRepository(JdbcClient jdbcClient, TimeProvider timeProvider) {
        this.jdbcClient = jdbcClient;
        this.timeProvider = timeProvider;
    }

    @Transactional(readOnly = true)
    public boolean existsVehicleByPlateForOtherDriver(String plateNumber, UUID driverId) {
        Integer count = jdbcClient.sql(
                        "SELECT COUNT(*) FROM vehicles WHERE LOWER(plate_number) = LOWER(:plate) AND driver_user_id <> :driverId")
                .param("plate", plateNumber.trim())
                .param("driverId", driverId)
                .query(Integer.class)
                .single();
        return count != null && count > 0;
    }

    @Transactional
    public void upsertVehicle(
            UUID driverId,
            String make,
            String model,
            int year,
            String color,
            String plateNumber,
            CarClass carClass,
            Instant now
    ) {
        jdbcClient.sql("""
                INSERT INTO vehicles (
                    id, driver_user_id, make, model, year, color, plate_number, car_class, approved, created_at, updated_at
                ) VALUES (
                    :id, :driverId, :make, :model, :year, :color, :plateNumber, :carClass, FALSE, :now, :now
                )
                ON CONFLICT (driver_user_id) DO UPDATE SET
                    make = EXCLUDED.make,
                    model = EXCLUDED.model,
                    year = EXCLUDED.year,
                    color = EXCLUDED.color,
                    plate_number = EXCLUDED.plate_number,
                    car_class = EXCLUDED.car_class,
                    approved = FALSE,
                    updated_at = EXCLUDED.updated_at
                """)
                .param("id", UUID.randomUUID())
                .param("driverId", driverId)
                .param("make", make.trim())
                .param("model", model.trim())
                .param("year", year)
                .param("color", color.trim())
                .param("plateNumber", plateNumber.trim())
                .param("carClass", carClass.name())
                .param("now", Timestamp.from(now))
                .update();
    }

    @Transactional
    public void updateVehicleApproval(UUID driverId, boolean approved) {
        jdbcClient.sql("UPDATE vehicles SET approved = :approved, updated_at = :now WHERE driver_user_id = :driverId")
                .param("approved", approved)
                .param("now", Timestamp.from(timeProvider.now()))
                .param("driverId", driverId)
                .update();
    }
}
