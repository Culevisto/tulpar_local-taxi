package kg.tulpar.model;

import jakarta.persistence.*;
import lombok.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "ride_orders")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RideOrder {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private double pickupLat;
    private double pickupLng;
    private double dropoffLat;
    private double dropoffLng;

    private String microAddressNote;
    private String tariff;
    private int offeredPriceSom;

    // SEARCHING, ASSIGNED, IN_PROGRESS, COMPLETED, CANCELLED
    private String status;

    private Long assignedDriverId;
    private LocalDateTime createdAt;
}
