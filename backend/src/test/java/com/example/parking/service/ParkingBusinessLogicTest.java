package com.example.parking.service;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

public class ParkingBusinessLogicTest {

    @Test
    void testRequiredSizeForVehicleType() {
        assertEquals("SMALL", ParkingSlotService.requiredSizeFor("TWO_WHEELER"));
        assertEquals("SMALL", ParkingSlotService.requiredSizeFor("two_wheeler"));
        assertEquals("MEDIUM", ParkingSlotService.requiredSizeFor("CAR"));
        assertEquals("MEDIUM", ParkingSlotService.requiredSizeFor("car"));
        assertEquals("LARGE", ParkingSlotService.requiredSizeFor("HEAVY_VEHICLE"));
        assertEquals("LARGE", ParkingSlotService.requiredSizeFor("heavy_vehicle"));

        assertThrows(RuntimeException.class, () -> {
            ParkingSlotService.requiredSizeFor("BICYCLE");
        });
    }

    @Test
    void testAuthoritativeBillableDurationBoundaries() {
        LocalDateTime checkIn = LocalDateTime.of(2026, 10, 10, 10, 0, 0);

        // 0s -> minimum 1 hour
        assertEquals(1L, ParkingSessionService.calculateBillableHours(
                checkIn, checkIn));

        // 59s -> 1 hour
        assertEquals(1L, ParkingSessionService.calculateBillableHours(
                checkIn, checkIn.plusSeconds(59)));

        // Exactly 60 minutes -> 1 hour
        assertEquals(1L, ParkingSessionService.calculateBillableHours(
                checkIn, checkIn.plusMinutes(60)));

        // 60 minutes and 1 second -> 2 hours (must match frontend ceiling)
        assertEquals(2L, ParkingSessionService.calculateBillableHours(
                checkIn, checkIn.plusMinutes(60).plusSeconds(1)));

        // Exactly 120 minutes -> 2 hours
        assertEquals(2L, ParkingSessionService.calculateBillableHours(
                checkIn, checkIn.plusMinutes(120)));

        // 120 minutes and 1 second -> 3 hours
        assertEquals(3L, ParkingSessionService.calculateBillableHours(
                checkIn, checkIn.plusMinutes(120).plusSeconds(1)));
    }

    @Test
    void testAuthoritativeFeeByVehicleType() {
        LocalDateTime checkIn = LocalDateTime.of(2026, 10, 10, 10, 0, 0);

        // 59 seconds -> 1 hour
        assertEquals(BigDecimal.valueOf(10), ParkingSessionService.calculateFee(
                checkIn, checkIn.plusSeconds(59), "TWO_WHEELER"));
        assertEquals(BigDecimal.valueOf(20), ParkingSessionService.calculateFee(
                checkIn, checkIn.plusSeconds(59), "CAR"));
        assertEquals(BigDecimal.valueOf(40), ParkingSessionService.calculateFee(
                checkIn, checkIn.plusSeconds(59), "HEAVY_VEHICLE"));

        // 60 minutes -> 1 hour
        assertEquals(BigDecimal.valueOf(20), ParkingSessionService.calculateFee(
                checkIn, checkIn.plusMinutes(60), "CAR"));

        // 60 minutes and 1 second -> 2 hours
        assertEquals(BigDecimal.valueOf(20), ParkingSessionService.calculateFee(
                checkIn, checkIn.plusMinutes(60).plusSeconds(1), "TWO_WHEELER"));
        assertEquals(BigDecimal.valueOf(40), ParkingSessionService.calculateFee(
                checkIn, checkIn.plusMinutes(60).plusSeconds(1), "CAR"));
        assertEquals(BigDecimal.valueOf(80), ParkingSessionService.calculateFee(
                checkIn, checkIn.plusMinutes(60).plusSeconds(1), "HEAVY_VEHICLE"));
    }
}
