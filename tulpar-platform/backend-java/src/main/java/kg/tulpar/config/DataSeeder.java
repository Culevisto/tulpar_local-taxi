package kg.tulpar.config;

import kg.tulpar.model.Driver;
import kg.tulpar.model.EntryPoint;
import kg.tulpar.repository.DriverRepository;
import kg.tulpar.repository.EntryPointRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class DataSeeder implements CommandLineRunner {

    private final DriverRepository driverRepository;
    private final EntryPointRepository entryPointRepository;

    @Override
    public void run(String... args) {
        if (driverRepository.count() == 0) {
            driverRepository.saveAll(List.of(
                Driver.builder().name("Азамат").carModel("Toyota Camry 70").plateNumber("01KG 777 AAA")
                        .tariff("ECONOM").visibilityStatus("FREE").lat(42.8775).lng(74.5990).rating(4.95).build(),
                Driver.builder().name("Бектур").carModel("Hyundai Sonata").plateNumber("01KG 412 BISH")
                        .tariff("ECONOM").visibilityStatus("FREE").lat(42.8710).lng(74.6110).rating(4.88).build(),
                Driver.builder().name("Айгуль (Женский тариф)").carModel("Kia K5").plateNumber("01KG 808 LADY")
                        .tariff("FEMALE").visibilityStatus("FREE").lat(42.8735).lng(74.5945).rating(5.00).build(),
                Driver.builder().name("Данияр (B2B Батч)").carModel("Honda Fit").plateNumber("01KG 305 BOX")
                        .tariff("B2B_BATCH").visibilityStatus("FREE").lat(42.8640).lng(74.5910).rating(4.91).build(),
                Driver.builder().name("Нурлан").carModel("Chevrolet Cobalt").plateNumber("01KG 519 PRO")
                        .tariff("ECONOM").visibilityStatus("FREE").lat(42.8520).lng(74.6180).rating(4.84).build(),
                // Невидимки (Stealth режим — по пути домой или скрытый резерв)
                Driver.builder().name("Руслан [Невидимка: по пути домой]").carModel("Toyota Prius").plateNumber("01KG 102 GHO")
                        .tariff("ECONOM").visibilityStatus("STEALTH").lat(42.8760).lng(74.6055).rating(4.92).build(),
                Driver.builder().name("Жылдыз [Невидимка: автоняня]").carModel("Lexus RX350").plateNumber("01KG 909 FAM")
                        .tariff("FEMALE").visibilityStatus("STEALTH").lat(42.8680).lng(74.5860).rating(4.99).build(),
                // Занятые
                Driver.builder().name("Тимур (На заказе)").carModel("Kia Optima").plateNumber("01KG 620 BUS")
                        .tariff("ECONOM").visibilityStatus("BUSY").lat(42.8805).lng(74.5880).rating(4.80).build()
            ));
        }

        if (entryPointRepository.count() == 0) {
            entryPointRepository.saveAll(List.of(
                EntryPoint.builder().title("ЖК Асанбай Ордо — Южный шлагбаум").note("Код шлагбаума: #4580, заезд со стороны Токомбаева")
                        .lat(42.8145).lng(74.6260).verifiedCount(14).build(),
                EntryPoint.builder().title("Арча-Бешик, ул. Чортекова 112").note("Синие ворота, ориентир магазин Береке")
                        .lat(42.8260).lng(74.5420).verifiedCount(9).build(),
                EntryPoint.builder().title("ТРЦ Asia Mall — Вход со стороны пр. Айтматова").note("Карман для высадки у главного входа")
                        .lat(42.8559).lng(74.5852).verifiedCount(32).build()
            ));
        }
    }
}
