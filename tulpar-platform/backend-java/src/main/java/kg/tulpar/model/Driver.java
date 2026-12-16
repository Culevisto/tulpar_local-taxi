package kg.tulpar.model;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "drivers")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Driver {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;
    private String carModel;
    private String plateNumber;

    // ECONOM, FEMALE, B2B_BATCH
    private String tariff;

    // FREE (виден всем), STEALTH (невидимка), BUSY (на заказе)
    private String visibilityStatus;

    private double lat;
    private double lng;
    private double heading;
    private double rating;
}
