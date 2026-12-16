package kg.tulpar.repository;

import kg.tulpar.model.RideOrder;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RideOrderRepository extends JpaRepository<RideOrder, Long> {
}
