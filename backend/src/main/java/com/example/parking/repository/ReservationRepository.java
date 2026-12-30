package com.example.parking.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.parking.model.Reservation;

import jakarta.persistence.LockModeType;

public interface ReservationRepository
        extends JpaRepository<Reservation, Long> {

    Optional<Reservation> findByReference(String reference);

    List<Reservation> findByVehicleUserEmailOrderByStartTimeDesc(String email);

    List<Reservation> findByVehicleId(Long vehicleId);

    List<Reservation> findByVehicleIdAndStatus(Long vehicleId, String status);

    List<Reservation> findByParkingSlotIdAndStatus(Long parkingSlotId, String status);

    List<Reservation> findByStatus(String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.vehicle.id = :vehicleId")
    List<Reservation> findByVehicleIdForUpdate(@Param("vehicleId") Long vehicleId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.vehicle.id = :vehicleId and r.status = :status")
    List<Reservation> findByVehicleIdAndStatusForUpdate(
            @Param("vehicleId") Long vehicleId,
            @Param("status") String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.parkingSlot.id = :parkingSlotId and r.status = :status")
    List<Reservation> findByParkingSlotIdAndStatusForUpdate(
            @Param("parkingSlotId") Long parkingSlotId,
            @Param("status") String status);

    @Query("select r.vehicle.id, r.parkingSlot.parkingLot.id, r.parkingSlot.id "
            + "from Reservation r where r.id = :id")
    List<Object[]> findTargetIdsById(@Param("id") Long id);

    @Query("select distinct r.parkingSlot.parkingLot.id from Reservation r "
            + "where r.status = 'CONFIRMED' and r.endTime <= :now "
            + "order by r.parkingSlot.parkingLot.id asc")
    List<Long> findLotIdsWithExpiredReservations(@Param("now") LocalDateTime now);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.parkingSlot.parkingLot.id = :lotId "
            + "and r.status = 'CONFIRMED' and r.endTime <= :now "
            + "order by r.parkingSlot.id asc")
    List<Reservation> findExpiredByLotIdForUpdate(
            @Param("lotId") Long lotId,
            @Param("now") LocalDateTime now);
}
