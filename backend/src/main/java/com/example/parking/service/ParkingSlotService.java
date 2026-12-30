package com.example.parking.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.parking.dto.AvailabilityResponse;
import com.example.parking.dto.ParkingSlotRequest;
import com.example.parking.model.ParkingLevel;
import com.example.parking.model.ParkingLot;
import com.example.parking.model.ParkingSlot;
import com.example.parking.model.Reservation;
import com.example.parking.repository.ParkingLevelRepository;
import com.example.parking.repository.ParkingLotRepository;
import com.example.parking.repository.ParkingSessionRepository;
import com.example.parking.repository.ParkingSlotRepository;
import com.example.parking.repository.ReservationRepository;

@Service
public class ParkingSlotService {

    private final ParkingSlotRepository parkingSlotRepository;
    private final ParkingLotRepository parkingLotRepository;
    private final ParkingLevelRepository parkingLevelRepository;
    private final ParkingSessionRepository parkingSessionRepository;
    private final ReservationRepository reservationRepository;
    private final UserRoleService userRoleService;

    public ParkingSlotService(
            ParkingSlotRepository parkingSlotRepository,
            ParkingLotRepository parkingLotRepository,
            ParkingLevelRepository parkingLevelRepository,
            ParkingSessionRepository parkingSessionRepository,
            ReservationRepository reservationRepository,
            UserRoleService userRoleService) {

        this.parkingSlotRepository = parkingSlotRepository;
        this.parkingLotRepository = parkingLotRepository;
        this.parkingLevelRepository = parkingLevelRepository;
        this.parkingSessionRepository = parkingSessionRepository;
        this.reservationRepository = reservationRepository;
        this.userRoleService = userRoleService;
    }

    @Transactional
    public ParkingSlot createSlot(
            Long parkingLotId,
            ParkingSlotRequest request,
            String email) {

        userRoleService.requireAdmin(email);

        ParkingLot parkingLot =
                parkingLotRepository.findByIdForUpdate(parkingLotId)
                        .orElseThrow(() ->
                                new RuntimeException(
                                        "Parking lot not found"));

        if (parkingSlotRepository
                .findBySlotNumberAndParkingLotId(
                        request.getSlotNumber(),
                        parkingLotId)
                .isPresent()) {

            throw new RuntimeException(
                    "Slot number already exists");
        }

        ParkingSlot slot = new ParkingSlot();

        slot.setSlotNumber(request.getSlotNumber());
        slot.setStatus("AVAILABLE");
        slot.setSize(request.getSize());
        slot.setParkingLot(parkingLot);

        LocalDateTime now = LocalDateTime.now();

        slot.setCreatedAt(now);
        slot.setUpdatedAt(now);

        ParkingSlot saved = parkingSlotRepository.saveAndFlush(slot);
        syncLotCounters(parkingLot);
        return saved;
    }

    public List<ParkingSlot> getSlotsByParkingLot(
            Long parkingLotId) {

        return parkingSlotRepository
                .findByParkingLotId(parkingLotId);
    }

    public List<ParkingSlot> getAvailableSlots(
            Long parkingLotId) {

        return parkingSlotRepository
                .findByParkingLotIdAndStatus(
                        parkingLotId,
                        "AVAILABLE");
    }

    @Transactional
    public void generateSlots(Long parkingLotId, String email) {

        userRoleService.requireAdmin(email);

        ParkingLot parkingLot =
                parkingLotRepository.findByIdForUpdate(parkingLotId)
                        .orElseThrow(() ->
                                new RuntimeException(
                                        "Parking lot not found"));

        List<ParkingSlot> existingSlots =
                parkingSlotRepository
                        .findByParkingLotId(parkingLotId);

        int existingCount = existingSlots.size();

        LocalDateTime now = LocalDateTime.now();

        for (int i = existingCount + 1;
             i <= parkingLot.getTotalSlots();
             i++) {

            ParkingSlot slot = new ParkingSlot();

            slot.setSlotNumber(
                    String.format("A%02d", i));

            slot.setStatus("AVAILABLE");

            if (i <= 4) {
                slot.setSize("SMALL");
            } else if (i <= 8) {
                slot.setSize("MEDIUM");
            } else {
                slot.setSize("LARGE");
            }

            slot.setParkingLot(parkingLot);
            slot.setCreatedAt(now);
            slot.setUpdatedAt(now);

            parkingSlotRepository.save(slot);
        }

        parkingSlotRepository.flush();
        syncLotCounters(parkingLot);
    }

    // =========================
    // LEVEL / AVAILABILITY / FIND
    // =========================

    public List<ParkingSlot> getSlotsByLevelCode(String levelCode) {
        return parkingSlotRepository
                .findByLevelLevelCode(levelCode.toUpperCase());
    }

    // Authoritative availability snapshot: global totals plus one
    // entry per parking level, computed from live slot rows.
    public AvailabilityResponse getAvailability() {
        List<ParkingSlot> slots = parkingSlotRepository.findAll();
        List<ParkingLevel> levels = parkingLevelRepository.findAll();
        levels.sort(Comparator.comparing(ParkingLevel::getLevelCode));

        AvailabilityResponse response = new AvailabilityResponse();
        response.setLevels(new ArrayList<>());

        Map<Long, AvailabilityResponse.LevelAvailability> byLevel =
                new HashMap<>();

        for (ParkingLevel level : levels) {
            AvailabilityResponse.LevelAvailability entry =
                    new AvailabilityResponse.LevelAvailability();
            entry.setLevelId(level.getId());
            entry.setLevelCode(level.getLevelCode());
            entry.setName(level.getName());
            entry.setCapacity(level.getCapacity());
            response.getLevels().add(entry);
            byLevel.put(level.getId(), entry);
        }

        for (ParkingSlot slot : slots) {
            String bucket = bucketOf(slot.getStatus());
            addTo(response, bucket);
            if (slot.getLevel() != null) {
                AvailabilityResponse.LevelAvailability entry =
                        byLevel.get(slot.getLevel().getId());
                if (entry != null) {
                    entry.setTotal(entry.getTotal() + 1);
                    addTo(entry, bucket);
                }
            }
        }

        response.setTotal(slots.size());
        return response;
    }

    private static String bucketOf(String status) {
        if ("AVAILABLE".equals(status)) return "AVAILABLE";
        if ("OCCUPIED".equals(status)) return "OCCUPIED";
        if ("RESERVED".equals(status)) return "RESERVED";
        return "OUT_OF_SERVICE";
    }

    private static void addTo(AvailabilityResponse response, String bucket) {
        switch (bucket) {
            case "AVAILABLE":
                response.setAvailable(response.getAvailable() + 1);
                break;
            case "OCCUPIED":
                response.setOccupied(response.getOccupied() + 1);
                break;
            case "RESERVED":
                response.setReserved(response.getReserved() + 1);
                break;
            default:
                response.setOutOfService(response.getOutOfService() + 1);
                break;
        }
    }

    private static void addTo(
            AvailabilityResponse.LevelAvailability entry,
            String bucket) {

        switch (bucket) {
            case "AVAILABLE":
                entry.setAvailable(entry.getAvailable() + 1);
                break;
            case "OCCUPIED":
                entry.setOccupied(entry.getOccupied() + 1);
                break;
            case "RESERVED":
                entry.setReserved(entry.getReserved() + 1);
                break;
            default:
                entry.setOutOfService(entry.getOutOfService() + 1);
                break;
        }
    }

    // Server-side compatible-slot search. Same size rules as check-in,
    // so the frontend can never approve a bay the server would reject.
    public ParkingSlot findCompatibleSlot(
            String vehicleType,
            String levelCode) {

        String requiredSize = requiredSizeFor(vehicleType);

        List<ParkingSlot> candidates =
                parkingSlotRepository.findByStatus("AVAILABLE");

        return candidates.stream()
                .filter(slot -> requiredSize.equalsIgnoreCase(slot.getSize()))
                .filter(slot -> levelCode == null
                        || levelCode.isBlank()
                        || (slot.getLevel() != null
                                && levelCode.equalsIgnoreCase(
                                        slot.getLevel().getLevelCode())))
                .sorted(Comparator.comparing(
                        ParkingSlot::getSlotNumber))
                .findFirst()
                .orElseThrow(() -> new RuntimeException(
                        "Compatible parking slot not found"));
    }

    public static String requiredSizeFor(String vehicleType) {
        if ("TWO_WHEELER".equalsIgnoreCase(vehicleType)) return "SMALL";
        if ("CAR".equalsIgnoreCase(vehicleType)) return "MEDIUM";
        if ("HEAVY_VEHICLE".equalsIgnoreCase(vehicleType)) return "LARGE";
        throw new RuntimeException("Unsupported vehicle type");
    }

    // Admin operations on individual bays (block a bay for maintenance,
    // hold it as reserved, or return it to service).
    @Transactional
    public ParkingSlot updateSlotStatus(
            Long slotId,
            String status,
            String email) {

        userRoleService.requireAdmin(email);

        String target = status == null ? "" : status.trim().toUpperCase();

        if (!target.equals("AVAILABLE")
                && !target.equals("RESERVED")
                && !target.equals("OUT_OF_SERVICE")) {
            throw new RuntimeException("Unsupported slot status");
        }

        Long lotId = parkingSlotRepository.findParkingLotIdById(slotId)
                .orElseThrow(() ->
                        new RuntimeException("Parking slot not found"));

        ParkingLot parkingLot = parkingLotRepository.findByIdForUpdate(lotId)
                .orElseThrow(() ->
                        new RuntimeException("Parking lot not found"));

        ParkingSlot slot = parkingSlotRepository.findByIdForUpdate(slotId)
                .orElseThrow(() ->
                        new RuntimeException("Parking slot not found"));

        if ("OCCUPIED".equals(slot.getStatus())
                || !parkingSessionRepository
                        .findByParkingSlotIdAndStatusForUpdate(
                                slotId, "ACTIVE")
                        .isEmpty()
                || !reservationRepository
                        .findByParkingSlotIdAndStatusForUpdate(
                                slotId, "ACTIVE")
                        .isEmpty()) {
            throw new RuntimeException(
                    "Occupied slots change only through check-out");
        }

        LocalDateTime now = LocalDateTime.now();
        List<Reservation> confirmedReservations = reservationRepository
                .findByParkingSlotIdAndStatusForUpdate(slotId, "CONFIRMED");
        boolean hasLiveReservation = confirmedReservations.stream()
                .anyMatch(r -> r.getEndTime().isAfter(now));
        if (hasLiveReservation && !"RESERVED".equals(target)) {
            throw new RuntimeException(
                    "Slot has a confirmed reservation; cancel the reservation before changing slot status");
        }
        for (Reservation r : confirmedReservations) {
            if (!r.getEndTime().isAfter(now)) {
                r.setStatus("EXPIRED");
                r.setUpdatedAt(now);
                reservationRepository.save(r);
            }
        }

        String previousStatus = slot.getStatus();
        slot.setStatus(target);
        slot.setUpdatedAt(now);

        ParkingSlot saved = parkingSlotRepository.saveAndFlush(slot);
        applyAvailableDelta(parkingLot, previousStatus, target);
        return saved;
    }

    /**
     * Updates availableSlots by the exact status transition delta on a
     * PESSIMISTIC_WRITE-locked (lot, slot) pair. Using the locked transition
     * avoids stale MVCC snapshot COUNT(*) reads under MySQL/TiDB REPEATABLE READ.
     */
    @Transactional
    public void applyAvailableDelta(
            ParkingLot lot,
            String previousStatus,
            String newStatus) {

        boolean wasAvailable = "AVAILABLE".equals(previousStatus);
        boolean isAvailable = "AVAILABLE".equals(newStatus);
        if (wasAvailable == isAvailable) {
            return;
        }
        applyAvailableDelta(lot, isAvailable ? 1 : -1);
    }

    @Transactional
    public void applyAvailableDelta(ParkingLot lot, int delta) {
        if (delta == 0) {
            return;
        }
        if (lot.getAvailableSlots() == null) {
            syncAvailableSlots(lot);
            return;
        }
        int updated = Math.max(0, lot.getAvailableSlots() + delta);
        if (lot.getTotalSlots() != null && lot.getTotalSlots() > 0) {
            updated = Math.min(lot.getTotalSlots(), updated);
        }
        lot.setAvailableSlots(updated);
        lot.setUpdatedAt(LocalDateTime.now());
        parkingLotRepository.save(lot);
    }

    // Authoritatively derives availableSlots from locked slot rows using a
    // locking current read so MySQL/TiDB REPEATABLE READ cannot read stale snapshots.
    @Transactional
    public void syncAvailableSlots(ParkingLot lot) {
        long available = parkingSlotRepository
                .findByParkingLotIdForUpdate(lot.getId())
                .stream()
                .filter(s -> "AVAILABLE".equals(s.getStatus()))
                .count();
        lot.setAvailableSlots((int) Math.max(0L, available));
        lot.setUpdatedAt(LocalDateTime.now());
        parkingLotRepository.save(lot);
    }

    @Transactional
    public void syncLotCounters(ParkingLot lot) {
        List<ParkingSlot> slots =
                parkingSlotRepository.findByParkingLotIdForUpdate(lot.getId());
        long total = slots.size();
        long available = slots.stream()
                .filter(s -> "AVAILABLE".equals(s.getStatus()))
                .count();
        lot.setTotalSlots((int) Math.max(0L, total));
        lot.setAvailableSlots((int) Math.max(0L, available));
        lot.setUpdatedAt(LocalDateTime.now());
        parkingLotRepository.save(lot);
    }
}
