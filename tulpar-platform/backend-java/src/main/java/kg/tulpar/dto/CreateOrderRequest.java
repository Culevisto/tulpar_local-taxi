package kg.tulpar.dto;

import lombok.Data;

@Data
public class CreateOrderRequest {
    private double pickupLat;
    private double pickupLng;
    private double dropoffLat;
    private double dropoffLng;
    private String microAddressNote;
    private String tariff = "ECONOM";
    private int price = 180;
}
