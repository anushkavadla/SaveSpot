package com.example.parking.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.parking.model.ParkingSlot;

import jakarta.persistence.LockModeType;

public interface ParkingSlotRepository
        extends JpaRepository<ParkingSlot, Long> {

    List<ParkingSlot> findByParkingLotId(Long parkingLotId);

    List<ParkingSlot> findByParkingLotIdAndStatus(
            Long parkingLotId,
            String status);

    Optional<ParkingSlot> findBySlotNumberAndParkingLotId(
            String slotNumber,
            Long parkingLotId);

    List<ParkingSlot> findByLevelId(Long levelId);

    List<ParkingSlot> findByLevelLevelCode(String levelCode);

    List<ParkingSlot> findByLevelLevelCodeAndStatus(
            String levelCode,
            String status);

    List<ParkingSlot> findByStatus(String status);

    long countByParkingLotId(Long parkingLotId);

    long countByParkingLotIdAndStatus(Long parkingLotId, String status);

    @Query("select s.parkingLot.id from ParkingSlot s where s.id = :id")
    Optional<Long> findParkingLotIdById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ParkingSlot s where s.id = :id")
    Optional<ParkingSlot> findByIdForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ParkingSlot s where s.parkingLot.id = :parkingLotId")
    List<ParkingSlot> findByParkingLotIdForUpdate(@Param("parkingLotId") Long parkingLotId);
}