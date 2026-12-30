package com.example.parking.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.parking.model.ParkingSession;

import jakarta.persistence.LockModeType;

public interface ParkingSessionRepository
        extends JpaRepository<ParkingSession, Long> {

    List<ParkingSession> findByStatus(String status);

    Optional<ParkingSession> findByPaymentReference(String paymentReference);

    List<ParkingSession> findByVehicleId(Long vehicleId);

    List<ParkingSession> findByVehicleIdAndStatus(
            Long vehicleId,
            String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select ps from ParkingSession ps where ps.id = :id")
    Optional<ParkingSession> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select ps from ParkingSession ps where ps.vehicle.id = :vehicleId")
    List<ParkingSession> findByVehicleIdForUpdate(@Param("vehicleId") Long vehicleId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select ps from ParkingSession ps where ps.vehicle.id = :vehicleId and ps.status = :status")
    List<ParkingSession> findByVehicleIdAndStatusForUpdate(
            @Param("vehicleId") Long vehicleId,
            @Param("status") String status);

    @Query("select ps.vehicle.id, ps.parkingSlot.parkingLot.id, ps.parkingSlot.id "
            + "from ParkingSession ps where ps.id = :id")
    List<Object[]> findTargetIdsById(@Param("id") Long id);

    List<ParkingSession> findByVehicleUserEmailOrderByCheckInTimeDesc(
            String email);

    List<ParkingSession> findByParkingSlotIdAndStatus(
            Long parkingSlotId,
            String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select ps from ParkingSession ps where ps.parkingSlot.id = :parkingSlotId and ps.status = :status")
    List<ParkingSession> findByParkingSlotIdAndStatusForUpdate(
            @Param("parkingSlotId") Long parkingSlotId,
            @Param("status") String status);
}