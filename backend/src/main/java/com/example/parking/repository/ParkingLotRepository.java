package com.example.parking.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.parking.model.ParkingLot;

import jakarta.persistence.LockModeType;

public interface ParkingLotRepository
        extends JpaRepository<ParkingLot, Long> {

    List<ParkingLot> findByActiveTrue();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from ParkingLot l where l.id = :id")
    Optional<ParkingLot> findByIdForUpdate(@Param("id") Long id);
}