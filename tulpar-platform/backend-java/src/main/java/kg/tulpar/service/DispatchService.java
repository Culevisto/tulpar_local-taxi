package kg.tulpar.service;

import kg.tulpar.dto.CreateOrderRequest;
import kg.tulpar.model.Driver;
import kg.tulpar.model.RideOrder;
import kg.tulpar.repository.DriverRepository;
import kg.tulpar.repository.RideOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class DispatchService {

    private final DriverRepository driverRepository;
    private final RideOrderRepository orderRepository;

    @Transactional
    public Map<String, Object> createAndAssignOrder(CreateOrderRequest req) {
        String requestedTariff = req.getTariff() != null ? req.getTariff() : "ECONOM";

        // Ищем ближайшего ВИДИМОГО (FREE) водителя. Невидимки (STEALTH) и занятые (BUSY) исключены.
        Driver nearest = driverRepository.findByVisibilityStatus("FREE").stream()
                .filter(d -> "ECONOM".equalsIgnoreCase(requestedTariff) || requestedTariff.equalsIgnoreCase(d.getTariff()))
                .min(Comparator.comparingDouble(d -> haversineKm(req.getPickupLat(), req.getPickupLng(), d.getLat(), d.getLng())))
                .orElse(null);

        if (nearest == null) {
            return Map.of(
                    "status", "NO_DRIVERS",
                    "message", "Нет свободных видимых водителей для тарифа " + requestedTariff
            );
        }

        nearest.setVisibilityStatus("BUSY");
        driverRepository.save(nearest);

        RideOrder order = RideOrder.builder()
                .pickupLat(req.getPickupLat())
                .pickupLng(req.getPickupLng())
                .dropoffLat(req.getDropoffLat())
                .dropoffLng(req.getDropoffLng())
                .microAddressNote(req.getMicroAddressNote())
                .tariff(requestedTariff)
                .offeredPriceSom(req.getPrice())
                .status("ASSIGNED")
                .assignedDriverId(nearest.getId())
                .createdAt(LocalDateTime.now())
                .build();

        RideOrder savedOrder = orderRepository.save(order);
        double distanceToPickupKm = Math.round(haversineKm(req.getPickupLat(), req.getPickupLng(), nearest.getLat(), nearest.getLng()) * 100.0) / 100.0;

        return Map.of(
                "status", "ASSIGNED",
                "orderId", savedOrder.getId(),
                "driver", nearest,
                "distanceToPickupKm", distanceToPickupKm,
                "finalPrice", req.getPrice()
        );
    }

    @Transactional
    public Driver completeRideByDriver(Long driverId, double dropoffLat, double dropoffLng) {
        Driver driver = driverRepository.findById(driverId)
                .orElseThrow(() -> new IllegalArgumentException("Водитель не найден: " + driverId));
        driver.setLat(dropoffLat);
        driver.setLng(dropoffLng);
        driver.setVisibilityStatus("FREE");
        return driverRepository.save(driver);
    }

    public double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double R = 6371.0;
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return R * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
