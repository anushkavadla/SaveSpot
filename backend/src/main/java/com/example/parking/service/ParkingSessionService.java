package com.example.parking.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.parking.dto.ParkingSessionRequest;
import com.example.parking.model.ParkingLot;
import com.example.parking.model.ParkingSession;
import com.example.parking.model.ParkingSlot;
import com.example.parking.model.User;
import com.example.parking.model.Vehicle;
import com.example.parking.repository.ParkingLotRepository;
import com.example.parking.repository.ParkingSessionRepository;
import com.example.parking.repository.ParkingSlotRepository;
import com.example.parking.repository.UserRepository;
import com.example.parking.repository.VehicleRepository;

@Service
public class ParkingSessionService {

    private final ParkingSessionRepository parkingSessionRepository;
    private final VehicleRepository vehicleRepository;
    private final ParkingSlotRepository parkingSlotRepository;
    private final ParkingLotRepository parkingLotRepository;
    private final ParkingSlotService parkingSlotService;
    private final UserRepository userRepository;
    private final ReservationService reservationService;

    public ParkingSessionService(
            ParkingSessionRepository parkingSessionRepository,
            VehicleRepository vehicleRepository,
            ParkingSlotRepository parkingSlotRepository,
            ParkingLotRepository parkingLotRepository,
            ParkingSlotService parkingSlotService,
            UserRepository userRepository,
            ReservationService reservationService) {

        this.parkingSessionRepository = parkingSessionRepository;
        this.vehicleRepository = vehicleRepository;
        this.parkingSlotRepository = parkingSlotRepository;
        this.parkingLotRepository = parkingLotRepository;
        this.parkingSlotService = parkingSlotService;
        this.userRepository = userRepository;
        this.reservationService = reservationService;
    }

    // =========================
    // CHECK-IN
    // =========================

    @Transactional
    public ParkingSession checkIn(
            ParkingSessionRequest request,
            String email) {

        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new RuntimeException("User not found"));

        // Lock hierarchy: Vehicle -> ParkingLot -> ParkingSlot.
        Vehicle vehicle = vehicleRepository.findByIdForUpdate(
                request.getVehicleId())
                .orElseThrow(() ->
                        new RuntimeException("Vehicle not found"));

        if (!vehicle.getUser().getId().equals(user.getId())) {

            throw new RuntimeException(
                    "You are not allowed to use this vehicle");
        }

        if (!parkingSessionRepository
                .findByVehicleIdAndStatusForUpdate(
                        vehicle.getId(), "ACTIVE")
                .isEmpty()) {

            throw new RuntimeException(
                    "Vehicle already has an active parking session");
        }

        Long lotId = parkingSlotRepository
                .findParkingLotIdById(request.getParkingSlotId())
                .orElseThrow(() ->
                        new RuntimeException(
                                "Parking slot not found"));

        ParkingLot parkingLot = parkingLotRepository.findByIdForUpdate(lotId)
                .orElseThrow(() ->
                        new RuntimeException("Parking lot not found"));

        if (!Boolean.TRUE.equals(parkingLot.getActive())) {

            throw new RuntimeException(
                    "Parking lot is not active");
        }

        ParkingSlot slot = parkingSlotRepository.findByIdForUpdate(
                request.getParkingSlotId())
                .orElseThrow(() ->
                        new RuntimeException(
                                "Parking slot not found"));

        boolean wasAvailable = "AVAILABLE".equals(slot.getStatus());

        if (!wasAvailable) {

            if ("RESERVED".equals(slot.getStatus())) {
                // The bay is held: only the owner of a live CONFIRMED
                // reservation for this exact vehicle + bay may proceed.
                reservationService.consumeForCheckIn(user, vehicle, slot);
            } else {
                throw new RuntimeException(
                        "Parking slot is not available");
            }
        }

        String requiredSize =
                ParkingSlotService.requiredSizeFor(vehicle.getVehicleType());

        if (!requiredSize.equalsIgnoreCase(
                slot.getSize())) {

            throw new RuntimeException(
                    "Vehicle cannot use this slot size");
        }

        if (wasAvailable
                && (parkingLot.getAvailableSlots() == null
                        || parkingLot.getAvailableSlots() <= 0)) {

            throw new RuntimeException(
                    "No available slots in this parking lot");
        }

        ParkingSession session =
                new ParkingSession();

        LocalDateTime now = LocalDateTime.now();

        session.setVehicle(vehicle);
        session.setParkingSlot(slot);
        session.setCheckInTime(now);

        session.setFee(BigDecimal.ZERO);
        session.setStatus("ACTIVE");
        session.setPaymentStatus("PENDING");

        String previousStatus = slot.getStatus();
        slot.setStatus("OCCUPIED");
        slot.setUpdatedAt(now);

        parkingSlotRepository.saveAndFlush(slot);
        parkingSlotService.applyAvailableDelta(
                parkingLot, previousStatus, "OCCUPIED");

        return parkingSessionRepository.save(session);
    }

    // =========================
    // CHECK-OUT
    // =========================

    @Transactional
    public ParkingSession checkOut(
            Long sessionId,
            String email,
            com.example.parking.dto.CheckoutRequest request) {

        User user = userRepository.findByEmail(email)
                .orElseThrow(() ->
                        new RuntimeException(
                                "User not found"));

        // Resolve scalar lock targets BEFORE loading entities into Hibernate L1
        // cache so concurrent check-out or status changes cannot read stale state.
        List<Object[]> targets = parkingSessionRepository.findTargetIdsById(sessionId);
        if (targets.isEmpty()) {
            throw new RuntimeException("Parking session not found");
        }
        Long vehicleId = (Long) targets.get(0)[0];
        Long lotId = (Long) targets.get(0)[1];
        Long slotId = (Long) targets.get(0)[2];

        // Lock hierarchy: Vehicle -> ParkingLot -> ParkingSlot -> ParkingSession.
        Vehicle vehicle = vehicleRepository.findByIdForUpdate(vehicleId)
                .orElseThrow(() ->
                        new RuntimeException("Vehicle not found"));

        ParkingLot parkingLot = parkingLotRepository.findByIdForUpdate(lotId)
                .orElseThrow(() ->
                        new RuntimeException("Parking lot not found"));

        ParkingSlot slot = parkingSlotRepository.findByIdForUpdate(slotId)
                .orElseThrow(() ->
                        new RuntimeException(
                                "Parking slot not found"));

        ParkingSession session =
                parkingSessionRepository.findByIdForUpdate(sessionId)
                        .orElseThrow(() ->
                                new RuntimeException(
                                        "Parking session not found"));

        if (!vehicle.getUser().getId().equals(user.getId())) {

            throw new RuntimeException(
                    "You are not allowed to check out this vehicle");
        }

        if (!"ACTIVE".equals(
                session.getStatus())) {

            throw new RuntimeException(
                    "Parking session is already completed");
        }

        // Payment is confirmed FIRST: any failure here leaves the
        // session ACTIVE, the bay OCCUPIED and nothing half-written.
        String method = request == null || request.getPaymentMethod() == null
                ? null
                : request.getPaymentMethod().trim().toUpperCase();

        if (!"UPI".equals(method)
                && !"CARD".equals(method)
                && !"CASH".equals(method)) {
            throw new RuntimeException(
                    "Payment method is required (UPI, CARD or CASH)");
        }

        String reference = request.getPaymentReference() == null
                ? null
                : request.getPaymentReference().trim();

        if (reference != null && !reference.matches("[A-Za-z0-9\\-]{1,40}")) {
            throw new RuntimeException("Invalid payment reference");
        }

        LocalDateTime checkOutTime =
                LocalDateTime.now();

        session.setCheckOutTime(
                checkOutTime);

        // =========================
        // CALCULATE PARKING TIME & FEE
        // =========================

        BigDecimal fee = calculateFee(
                session.getCheckInTime(),
                checkOutTime,
                vehicle.getVehicleType());

        session.setFee(fee);
        session.setStatus("COMPLETED");
        session.setPaymentStatus("PAID");
        session.setPaymentMethod(method);
        session.setPaymentReference(
                reference != null ? reference : newPaymentReference());
        session.setPaidAt(checkOutTime);

        // =========================
        // FREE PARKING SLOT
        // =========================

        String previousStatus = slot.getStatus();
        slot.setStatus("AVAILABLE");
        slot.setUpdatedAt(checkOutTime);

        // Close the linked reservation hold, if the session started
        // from one. Best-effort: never breaks the checkout flow.
        reservationService.completeForSession(
                vehicle, slot);

        parkingSlotRepository.saveAndFlush(slot);
        parkingSlotService.applyAvailableDelta(
                parkingLot, previousStatus, "AVAILABLE");

        return parkingSessionRepository.save(session);
    }

    /**
     * Authoritative billable hours: ceiling on elapsed milliseconds (matching
     * the frontend timer estimator), with a minimum of 1 billable hour.
     */
    public static long calculateBillableHours(
            LocalDateTime checkInTime,
            LocalDateTime checkOutTime) {

        long millis = Math.max(
                0L,
                Duration.between(checkInTime, checkOutTime).toMillis());
        long hours = (millis + 3_599_999L) / 3_600_000L;
        return Math.max(1L, hours);
    }

    public static BigDecimal hourlyRateFor(String vehicleType) {
        if ("TWO_WHEELER".equalsIgnoreCase(vehicleType)) {
            return BigDecimal.valueOf(10);
        }
        if ("CAR".equalsIgnoreCase(vehicleType)) {
            return BigDecimal.valueOf(20);
        }
        if ("HEAVY_VEHICLE".equalsIgnoreCase(vehicleType)) {
            return BigDecimal.valueOf(40);
        }
        throw new RuntimeException("Unsupported vehicle type");
    }

    public static BigDecimal calculateFee(
            LocalDateTime checkInTime,
            LocalDateTime checkOutTime,
            String vehicleType) {

        long hours = calculateBillableHours(checkInTime, checkOutTime);
        return hourlyRateFor(vehicleType).multiply(BigDecimal.valueOf(hours));
    }

    private String newPaymentReference() {
        for (int i = 0; i < 5; i++) {
            String ref = "PAY-"
                    + java.util.UUID.randomUUID().toString()
                            .replace("-", "")
                            .substring(0, 8)
                            .toUpperCase();
            if (parkingSessionRepository
                    .findByPaymentReference(ref).isEmpty()) {
                return ref;
            }
        }
        throw new RuntimeException("Could not generate payment reference");
    }

    // =========================
    // GET MY PARKING HISTORY
    // =========================

    public List<ParkingSession> getMySessions(
            String email) {

        return parkingSessionRepository
                .findByVehicleUserEmailOrderByCheckInTimeDesc(
                        email);
    }
}