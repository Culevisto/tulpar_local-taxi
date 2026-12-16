package kg.tulpar.controller;

import kg.tulpar.dto.CreateOrderRequest;
import kg.tulpar.model.Driver;
import kg.tulpar.model.EntryPoint;
import kg.tulpar.model.RideOrder;
import kg.tulpar.repository.DriverRepository;
import kg.tulpar.repository.EntryPointRepository;
import kg.tulpar.repository.RideOrderRepository;
import kg.tulpar.service.DispatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
public class DispatchController {

    private final DriverRepository driverRepository;
    private final RideOrderRepository orderRepository;
    private final EntryPointRepository entryPointRepository;
    private final DispatchService dispatchService;

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
                "status", "UP",
                "service", "tulpar-backend",
                "driversCount", driverRepository.count()
        );
    }

    @GetMapping("/drivers")
    public List<Driver> getDrivers(@RequestParam(defaultValue = "true") boolean includeStealth) {
        if (includeStealth) {
            return driverRepository.findAll();
        }
        return driverRepository.findAll().stream()
                .filter(d -> !"STEALTH".equalsIgnoreCase(d.getVisibilityStatus()))
                .toList();
    }

    @PostMapping("/drivers/{id}/location")
    public Driver updateDriverLocation(@PathVariable Long id, @RequestBody Map<String, Double> payload) {
        Driver driver = driverRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Driver not found"));
        if (payload.containsKey("lat")) driver.setLat(payload.get("lat"));
        if (payload.containsKey("lng")) driver.setLng(payload.get("lng"));
        if (payload.containsKey("heading")) driver.setHeading(payload.get("heading"));
        return driverRepository.save(driver);
    }

    @PatchMapping("/drivers/{id}/visibility")
    public Driver toggleVisibility(@PathVariable Long id, @RequestBody Map<String, String> payload) {
        Driver driver = driverRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Driver not found"));
        driver.setVisibilityStatus(payload.getOrDefault("visibilityStatus", "FREE"));
        return driverRepository.save(driver);
    }

    @PostMapping("/orders")
    public Map<String, Object> createOrder(@RequestBody CreateOrderRequest request) {
        return dispatchService.createAndAssignOrder(request);
    }

    @GetMapping("/orders")
    public List<RideOrder> getOrders() {
        return orderRepository.findAll();
    }

    @PostMapping("/orders/complete/{driverId}")
    public Driver completeOrder(@PathVariable Long driverId, @RequestBody Map<String, Double> coords) {
        double lat = coords.getOrDefault("lat", 42.8746);
        double lng = coords.getOrDefault("lng", 74.6037);
        return dispatchService.completeRideByDriver(driverId, lat, lng);
    }

    @GetMapping("/entry-points")
    public List<EntryPoint> getEntryPoints() {
        return entryPointRepository.findAll();
    }

    @PostMapping("/entry-points")
    public EntryPoint addEntryPoint(@RequestBody EntryPoint point) {
        point.setVerifiedCount(1);
        return entryPointRepository.save(point);
    }
}
