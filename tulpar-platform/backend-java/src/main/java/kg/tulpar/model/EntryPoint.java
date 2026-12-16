package kg.tulpar.model;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "entry_points")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EntryPoint {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String title;
    private String note;
    private double lat;
    private double lng;
    private int verifiedCount;
}
