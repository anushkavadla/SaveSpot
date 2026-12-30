package com.example.parking.service;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.example.parking.dto.CheckoutRequest;
import com.example.parking.dto.ParkingSessionRequest;
import com.example.parking.dto.ReservationRequest;
import com.example.parking.dto.SignupRequest;
import com.example.parking.dto.VehicleRequest;
import com.example.parking.model.ParkingLot;
import com.example.parking.model.ParkingSession;
import com.example.parking.model.ParkingSlot;
import com.example.parking.model.Reservation;
import com.example.parking.model.User;
import com.example.parking.model.Vehicle;
import com.example.parking.repository.ParkingLotRepository;
import com.example.parking.repository.ParkingSessionRepository;
import com.example.parking.repository.ParkingSlotRepository;
import com.example.parking.repository.ReservationRepository;
import com.example.parking.repository.UserRepository;
import com.example.parking.repository.VehicleRepository;

/**
 * Verifies Phase P0-B data integrity guarantees against a real Spring/JPA
 * transaction manager and H2 (MySQL mode):
 * - ParkingLot.availableSlots accuracy across all slot state transitions
 * - Reserved slot check-in without double-decrement
 * - Pessimistic-lock concurrency protection against double-booking
 * - Vehicle deletion guards for sessions and reservations
 * - Vehicle type immutability during an ACTIVE session
 * - End-to-end checkout billing at exact duration boundaries
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:integritytest;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "app.jwt.secret=test-only-jwt-signing-secret-0123456789abcdef"
})
class ParkingDataIntegrityIntegrationTest {

    private static final DateTimeFormatter ISO =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    @Autowired
    private AuthService authService;
    @Autowired
    private VehicleService vehicleService;
    @Autowired
    private ParkingSlotService parkingSlotService;
    @Autowired
    private ParkingSessionService parkingSessionService;
    @Autowired
    private ReservationService reservationService;
    @Autowired
    private ParkingLotRepository parkingLotRepository;
    @Autowired
    private ParkingSlotRepository parkingSlotRepository;
    @Autowired
    private ParkingSessionRepository parkingSessionRepository;
    @Autowired
    private ReservationRepository reservationRepository;
    @Autowired
    private VehicleRepository vehicleRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private FacilitySeedService facilitySeedService;

    @BeforeEach
    void cleanSlate() {
        parkingSessionRepository.deleteAll();
        reservationRepository.deleteAll();
        vehicleRepository.deleteAll();
        userRepository.deleteAll();
        parkingSlotRepository.deleteAll();
        parkingLotRepository.deleteAll();
        facilitySeedService.seedIfNeeded();
    }

    private String createUser(String email, String role) {
        SignupRequest req = new SignupRequest();
        req.setName("Tester");
        req.setEmail(email);
        req.setPassword("TestPass123");
        authService.signup(req);
        if ("ADMIN".equals(role)) {
            User user = userRepository.findByEmail(email).orElseThrow();
            user.setRole("ADMIN");
            userRepository.save(user);
        }
        return email;
    }

    private Vehicle createVehicle(String email, String plate, String type) {
        VehicleRequest req = new VehicleRequest();
        req.setVehicleNumber(plate);
        req.setVehicleType(type);
        req.setBrand("Brand");
        req.setModel("Model");
        return vehicleService.registerVehicle(req, email);
    }

    private ParkingLot mainLot() {
        return parkingLotRepository.findByActiveTrue().get(0);
    }

    @Test
    void availabilityCounterStaysExactAcrossAllSlotTransitions() {
        String admin = createUser("admin@test.com", "ADMIN");
        String driver = createUser("driver@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09AA1001", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");
        Long lotId = mainLot().getId();

        assertEquals(120, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        // 1. AVAILABLE -> OCCUPIED -> AVAILABLE
        ParkingSessionRequest checkInReq = new ParkingSessionRequest();
        checkInReq.setVehicleId(car.getId());
        checkInReq.setParkingSlotId(slot.getId());
        ParkingSession session = parkingSessionService.checkIn(checkInReq, driver);
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        CheckoutRequest checkout = new CheckoutRequest();
        checkout.setPaymentMethod("UPI");
        parkingSessionService.checkOut(session.getId(), driver, checkout);
        assertEquals(120, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        // 2. AVAILABLE -> RESERVED -> AVAILABLE (cancel)
        ReservationRequest rsvReq = new ReservationRequest();
        rsvReq.setVehicleId(car.getId());
        rsvReq.setParkingSlotId(slot.getId());
        rsvReq.setStartTime(LocalDateTime.now().plusMinutes(2).format(ISO));
        rsvReq.setEndTime(LocalDateTime.now().plusHours(2).format(ISO));
        Reservation rsv = reservationService.createReservation(rsvReq, driver);
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        reservationService.cancelReservation(rsv.getId(), driver);
        assertEquals(120, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        // 3. AVAILABLE -> RESERVED -> OCCUPIED -> AVAILABLE (no double-decrement on reserved check-in)
        Reservation activeRsv = reservationService.createReservation(rsvReq, driver);
        assertEquals("CONFIRMED", activeRsv.getStatus());
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        ParkingSession reservedSession = parkingSessionService.checkIn(checkInReq, driver);
        assertEquals("OCCUPIED", parkingSlotRepository.findById(slot.getId()).orElseThrow().getStatus());
        // Still 119 — NOT 118!
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        parkingSessionService.checkOut(reservedSession.getId(), driver, checkout);
        assertEquals(120, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        // 4. Admin status transitions (AVAILABLE -> OUT_OF_SERVICE -> RESERVED -> AVAILABLE)
        parkingSlotService.updateSlotStatus(slot.getId(), "OUT_OF_SERVICE", admin);
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        parkingSlotService.updateSlotStatus(slot.getId(), "RESERVED", admin);
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        parkingSlotService.updateSlotStatus(slot.getId(), "AVAILABLE", admin);
        assertEquals(120, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());
    }

    @Test
    void reservedCheckInSucceedsEvenWhenLotAvailableSlotsIsZero() {
        String driver = createUser("solo@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09AA1002", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");
        ParkingLot lot = mainLot();

        // Simulate all other bays non-available so this reservation leaves 0 free bays.
        for (ParkingSlot s : parkingSlotRepository.findByParkingLotId(lot.getId())) {
            if (!s.getId().equals(slot.getId())) {
                s.setStatus("OCCUPIED");
                parkingSlotRepository.save(s);
            }
        }
        lot.setAvailableSlots(1);
        parkingLotRepository.save(lot);

        ReservationRequest rsvReq = new ReservationRequest();
        rsvReq.setVehicleId(car.getId());
        rsvReq.setParkingSlotId(slot.getId());
        rsvReq.setStartTime(LocalDateTime.now().plusMinutes(1).format(ISO));
        rsvReq.setEndTime(LocalDateTime.now().plusHours(1).format(ISO));
        reservationService.createReservation(rsvReq, driver);
        assertEquals(0, parkingLotRepository.findById(lot.getId()).orElseThrow().getAvailableSlots());

        ParkingSessionRequest checkInReq = new ParkingSessionRequest();
        checkInReq.setVehicleId(car.getId());
        checkInReq.setParkingSlotId(slot.getId());
        ParkingSession session = parkingSessionService.checkIn(checkInReq, driver);

        assertEquals("ACTIVE", session.getStatus());
        assertEquals(0, parkingLotRepository.findById(lot.getId()).orElseThrow().getAvailableSlots());
    }

    @Test
    void concurrentCheckInAllowsOnlyOneWinnerPerSlot() throws Exception {
        String u1 = createUser("race1@test.com", "USER");
        String u2 = createUser("race2@test.com", "USER");
        Vehicle v1 = createVehicle(u1, "TS09RC0001", "CAR");
        Vehicle v2 = createVehicle(u2, "TS09RC0002", "CAR");
        ParkingSlot target = parkingSlotService.findCompatibleSlot("CAR", "P1");
        Long lotId = mainLot().getId();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Callable<Boolean> task1 = () -> {
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            ParkingSessionRequest req = new ParkingSessionRequest();
            req.setVehicleId(v1.getId());
            req.setParkingSlotId(target.getId());
            try {
                parkingSessionService.checkIn(req, u1);
                return true;
            } catch (RuntimeException ex) {
                return false;
            }
        };
        Callable<Boolean> task2 = () -> {
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            ParkingSessionRequest req = new ParkingSessionRequest();
            req.setVehicleId(v2.getId());
            req.setParkingSlotId(target.getId());
            try {
                parkingSessionService.checkIn(req, u2);
                return true;
            } catch (RuntimeException ex) {
                return false;
            }
        };

        Future<Boolean> f1 = pool.submit(task1);
        Future<Boolean> f2 = pool.submit(task2);
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        int successes = (f1.get(10, TimeUnit.SECONDS) ? 1 : 0)
                + (f2.get(10, TimeUnit.SECONDS) ? 1 : 0);
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals(1, successes);
        assertEquals(1, parkingSessionRepository
                .findByParkingSlotIdAndStatus(target.getId(), "ACTIVE").size());
        assertEquals("OCCUPIED",
                parkingSlotRepository.findById(target.getId()).orElseThrow().getStatus());
        assertEquals(119,
                parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());
    }

    @Test
    void concurrentReservationAllowsOnlyOneWinnerPerSlot() throws Exception {
        String u1 = createUser("rsv1@test.com", "USER");
        String u2 = createUser("rsv2@test.com", "USER");
        Vehicle v1 = createVehicle(u1, "TS09RS0001", "CAR");
        Vehicle v2 = createVehicle(u2, "TS09RS0002", "CAR");
        ParkingSlot target = parkingSlotService.findCompatibleSlot("CAR", "P2");
        Long lotId = mainLot().getId();

        String sTime = LocalDateTime.now().plusMinutes(10).format(ISO);
        String eTime = LocalDateTime.now().plusHours(2).format(ISO);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();

        for (Object[] pair : new Object[][] { { u1, v1 }, { u2, v2 } }) {
            String email = (String) pair[0];
            Vehicle vehicle = (Vehicle) pair[1];
            futures.add(pool.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                ReservationRequest req = new ReservationRequest();
                req.setVehicleId(vehicle.getId());
                req.setParkingSlotId(target.getId());
                req.setStartTime(sTime);
                req.setEndTime(eTime);
                try {
                    reservationService.createReservation(req, email);
                    return true;
                } catch (RuntimeException ex) {
                    return false;
                }
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        int successes = 0;
        for (Future<Boolean> f : futures) {
            if (f.get(10, TimeUnit.SECONDS)) successes++;
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals(1, successes);
        assertEquals(1, reservationRepository
                .findByParkingSlotIdAndStatus(target.getId(), "CONFIRMED").size());
        assertEquals("RESERVED",
                parkingSlotRepository.findById(target.getId()).orElseThrow().getStatus());
        assertEquals(119,
                parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());
    }

    @Test
    void vehicleDeletionRejectsExistingReservationsAndSessionsCleanly() {
        String driver = createUser("del@test.com", "USER");
        Vehicle withReservation = createVehicle(driver, "TS09DL0001", "CAR");
        Vehicle withSession = createVehicle(driver, "TS09DL0002", "CAR");
        Vehicle spare = createVehicle(driver, "TS09DL0003", "TWO_WHEELER");

        ParkingSlot slot1 = parkingSlotService.findCompatibleSlot("CAR", "P1");
        ReservationRequest rsvReq = new ReservationRequest();
        rsvReq.setVehicleId(withReservation.getId());
        rsvReq.setParkingSlotId(slot1.getId());
        rsvReq.setStartTime(LocalDateTime.now().plusMinutes(5).format(ISO));
        rsvReq.setEndTime(LocalDateTime.now().plusHours(1).format(ISO));
        Reservation rsv = reservationService.createReservation(rsvReq, driver);
        reservationService.cancelReservation(rsv.getId(), driver);

        RuntimeException rsvEx = assertThrows(RuntimeException.class,
                () -> vehicleService.deleteVehicle(withReservation.getId(), driver));
        assertTrue(rsvEx.getMessage().toLowerCase().contains("reservation"));

        ParkingSessionRequest checkInReq = new ParkingSessionRequest();
        checkInReq.setVehicleId(withSession.getId());
        checkInReq.setParkingSlotId(slot1.getId());
        ParkingSession session = parkingSessionService.checkIn(checkInReq, driver);
        CheckoutRequest checkout = new CheckoutRequest();
        checkout.setPaymentMethod("CASH");
        parkingSessionService.checkOut(session.getId(), driver, checkout);

        RuntimeException histEx = assertThrows(RuntimeException.class,
                () -> vehicleService.deleteVehicle(withSession.getId(), driver));
        assertTrue(histEx.getMessage().toLowerCase().contains("parking history"));

        vehicleService.deleteVehicle(spare.getId(), driver);
        assertFalse(vehicleRepository.findById(spare.getId()).isPresent());
    }

    @Test
    void vehicleTypeCannotChangeDuringActiveSession() {
        String driver = createUser("edit@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09ED0001", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");

        ParkingSessionRequest checkInReq = new ParkingSessionRequest();
        checkInReq.setVehicleId(car.getId());
        checkInReq.setParkingSlotId(slot.getId());
        ParkingSession session = parkingSessionService.checkIn(checkInReq, driver);

        VehicleRequest typeChange = new VehicleRequest();
        typeChange.setVehicleNumber("TS09ED0001");
        typeChange.setVehicleType("HEAVY_VEHICLE");
        typeChange.setBrand("Brand");
        typeChange.setModel("Model");

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> vehicleService.updateVehicle(car.getId(), typeChange, driver));
        assertTrue(ex.getMessage().toLowerCase().contains("active parking session"));
        assertEquals("CAR",
                vehicleRepository.findById(car.getId()).orElseThrow().getVehicleType());

        // Same vehicleType update (brand/model) remains allowed.
        VehicleRequest modelOnly = new VehicleRequest();
        modelOnly.setVehicleNumber("TS09ED0001");
        modelOnly.setVehicleType("CAR");
        modelOnly.setBrand("Hyundai");
        modelOnly.setModel("Verna");
        Vehicle updated = vehicleService.updateVehicle(car.getId(), modelOnly, driver);
        assertEquals("Verna", updated.getModel());

        CheckoutRequest checkout = new CheckoutRequest();
        checkout.setPaymentMethod("CARD");
        ParkingSession done = parkingSessionService.checkOut(session.getId(), driver, checkout);
        assertEquals(0, BigDecimal.valueOf(20).compareTo(done.getFee()));
    }

    @Test
    void checkOutChargesTwoHoursAtSixtyMinutesAndOneSecond() {
        String driver = createUser("bill@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09BL0001", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");

        ParkingSessionRequest checkInReq = new ParkingSessionRequest();
        checkInReq.setVehicleId(car.getId());
        checkInReq.setParkingSlotId(slot.getId());
        ParkingSession session = parkingSessionService.checkIn(checkInReq, driver);

        // Backdate check-in by 60 minutes and 1 second so checkout bills 2 hours (INR 40).
        session.setCheckInTime(LocalDateTime.now().minusMinutes(60).minusSeconds(1));
        parkingSessionRepository.save(session);

        CheckoutRequest checkout = new CheckoutRequest();
        checkout.setPaymentMethod("UPI");
        ParkingSession completed = parkingSessionService.checkOut(session.getId(), driver, checkout);

        assertEquals("COMPLETED", completed.getStatus());
        assertEquals(0, BigDecimal.valueOf(40).compareTo(completed.getFee()));
    }

    @Test
    void concurrentCheckOutAllowsOnlyOneCompletionAndPreservesPaymentReference() throws Exception {
        String driver = createUser("doubleout@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09CO0001", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");
        Long lotId = mainLot().getId();

        ParkingSessionRequest checkInReq = new ParkingSessionRequest();
        checkInReq.setVehicleId(car.getId());
        checkInReq.setParkingSlotId(slot.getId());
        ParkingSession session = parkingSessionService.checkIn(checkInReq, driver);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        List<Future<ParkingSession>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            final String method = i == 0 ? "UPI" : "CARD";
            futures.add(pool.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                CheckoutRequest req = new CheckoutRequest();
                req.setPaymentMethod(method);
                try {
                    return parkingSessionService.checkOut(session.getId(), driver, req);
                } catch (RuntimeException ex) {
                    return null;
                }
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        List<ParkingSession> completed = new ArrayList<>();
        for (Future<ParkingSession> f : futures) {
            ParkingSession res = f.get(10, TimeUnit.SECONDS);
            if (res != null) {
                completed.add(res);
            }
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals(1, completed.size());
        ParkingSession persisted = parkingSessionRepository.findById(session.getId()).orElseThrow();
        assertEquals("COMPLETED", persisted.getStatus());
        assertEquals(completed.get(0).getPaymentReference(), persisted.getPaymentReference());
        assertEquals("AVAILABLE", parkingSlotRepository.findById(slot.getId()).orElseThrow().getStatus());
        assertEquals(120, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());
    }

    @Test
    void concurrentCheckInAndCancelReservationNeverFreesOccupiedSlot() throws Exception {
        String driver = createUser("racecancel@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09CC0001", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");
        Long lotId = mainLot().getId();

        ReservationRequest rsvReq = new ReservationRequest();
        rsvReq.setVehicleId(car.getId());
        rsvReq.setParkingSlotId(slot.getId());
        rsvReq.setStartTime(LocalDateTime.now().plusMinutes(1).format(ISO));
        rsvReq.setEndTime(LocalDateTime.now().plusHours(2).format(ISO));
        Reservation rsv = reservationService.createReservation(rsvReq, driver);
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Future<Boolean> checkInWinner = pool.submit(() -> {
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            ParkingSessionRequest checkInReq = new ParkingSessionRequest();
            checkInReq.setVehicleId(car.getId());
            checkInReq.setParkingSlotId(slot.getId());
            try {
                parkingSessionService.checkIn(checkInReq, driver);
                return true;
            } catch (RuntimeException ex) {
                return false;
            }
        });

        Future<Boolean> cancelWinner = pool.submit(() -> {
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            try {
                reservationService.cancelReservation(rsv.getId(), driver);
                return true;
            } catch (RuntimeException ex) {
                return false;
            }
        });

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        boolean checkedIn = checkInWinner.get(10, TimeUnit.SECONDS);
        boolean cancelled = cancelWinner.get(10, TimeUnit.SECONDS);
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        assertTrue(checkedIn, "Check-in must succeed whether before or after cancellation");
        Reservation finalRsv = reservationRepository.findById(rsv.getId()).orElseThrow();
        ParkingSlot finalSlot = parkingSlotRepository.findById(slot.getId()).orElseThrow();
        int finalAvail = parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots();

        assertEquals(1, parkingSessionRepository.findByVehicleIdAndStatus(car.getId(), "ACTIVE").size());
        assertEquals("OCCUPIED", finalSlot.getStatus());
        assertEquals(119, finalAvail);
        assertEquals(cancelled ? "CANCELLED" : "ACTIVE", finalRsv.getStatus());
    }

    @Test
    void concurrentSameVehicleCheckInAllowsOnlyOneActiveSession() throws Exception {
        String driver = createUser("sameveh@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09SV0001", "CAR");
        ParkingSlot slot1 = parkingSlotService.findCompatibleSlot("CAR", "P1");
        ParkingSlot slot2 = parkingSlotService.findCompatibleSlot("CAR", "P2");
        Long lotId = mainLot().getId();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> futures = new ArrayList<>();

        for (ParkingSlot s : new ParkingSlot[] { slot1, slot2 }) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                ParkingSessionRequest req = new ParkingSessionRequest();
                req.setVehicleId(car.getId());
                req.setParkingSlotId(s.getId());
                try {
                    parkingSessionService.checkIn(req, driver);
                    return true;
                } catch (RuntimeException ex) {
                    return false;
                }
            }));
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        int successes = 0;
        for (Future<Boolean> f : futures) {
            if (f.get(10, TimeUnit.SECONDS)) successes++;
        }
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals(1, successes);
        assertEquals(1, parkingSessionRepository.findByVehicleIdAndStatus(car.getId(), "ACTIVE").size());
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());
    }

    @Test
    void sweepExpiredExpiresPastHoldsAndPreservesFutureHolds() {
        String driver1 = createUser("exp1@test.com", "USER");
        String driver2 = createUser("exp2@test.com", "USER");
        Vehicle v1 = createVehicle(driver1, "TS09EX0001", "CAR");
        Vehicle v2 = createVehicle(driver2, "TS09EX0002", "CAR");
        ParkingSlot slot1 = parkingSlotService.findCompatibleSlot("CAR", "P1");
        ParkingSlot slot2 = parkingSlotService.findCompatibleSlot("CAR", "P2");
        Long lotId = mainLot().getId();

        ReservationRequest req1 = new ReservationRequest();
        req1.setVehicleId(v1.getId());
        req1.setParkingSlotId(slot1.getId());
        req1.setStartTime(LocalDateTime.now().plusMinutes(1).format(ISO));
        req1.setEndTime(LocalDateTime.now().plusHours(1).format(ISO));
        Reservation pastRsv = reservationService.createReservation(req1, driver1);

        ReservationRequest req2 = new ReservationRequest();
        req2.setVehicleId(v2.getId());
        req2.setParkingSlotId(slot2.getId());
        req2.setStartTime(LocalDateTime.now().plusMinutes(5).format(ISO));
        req2.setEndTime(LocalDateTime.now().plusHours(2).format(ISO));
        Reservation futureRsv = reservationService.createReservation(req2, driver2);
        assertEquals(118, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        // Move pastRsv endTime into the past to simulate expiration.
        pastRsv.setStartTime(LocalDateTime.now().minusHours(2));
        pastRsv.setEndTime(LocalDateTime.now().minusMinutes(5));
        reservationRepository.save(pastRsv);

        reservationService.sweepExpired();

        assertEquals("EXPIRED", reservationRepository.findById(pastRsv.getId()).orElseThrow().getStatus());
        assertEquals("AVAILABLE", parkingSlotRepository.findById(slot1.getId()).orElseThrow().getStatus());

        assertEquals("CONFIRMED", reservationRepository.findById(futureRsv.getId()).orElseThrow().getStatus());
        assertEquals("RESERVED", parkingSlotRepository.findById(slot2.getId()).orElseThrow().getStatus());

        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());
    }

    @Test
    void adminCannotOverrideReservedSlotWhileConfirmedReservationExists() {
        String admin = createUser("adminrsv@test.com", "ADMIN");
        String driver = createUser("userrsv@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09AR0001", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");
        Long lotId = mainLot().getId();

        ReservationRequest rsvReq = new ReservationRequest();
        rsvReq.setVehicleId(car.getId());
        rsvReq.setParkingSlotId(slot.getId());
        rsvReq.setStartTime(LocalDateTime.now().plusMinutes(5).format(ISO));
        rsvReq.setEndTime(LocalDateTime.now().plusHours(2).format(ISO));
        Reservation rsv = reservationService.createReservation(rsvReq, driver);
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        RuntimeException availEx = assertThrows(RuntimeException.class,
                () -> parkingSlotService.updateSlotStatus(slot.getId(), "AVAILABLE", admin));
        assertTrue(availEx.getMessage().toLowerCase().contains("confirmed reservation"));

        RuntimeException oosEx = assertThrows(RuntimeException.class,
                () -> parkingSlotService.updateSlotStatus(slot.getId(), "OUT_OF_SERVICE", admin));
        assertTrue(oosEx.getMessage().toLowerCase().contains("confirmed reservation"));

        assertEquals("RESERVED", parkingSlotRepository.findById(slot.getId()).orElseThrow().getStatus());
        assertEquals("CONFIRMED", reservationRepository.findById(rsv.getId()).orElseThrow().getStatus());
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        reservationService.cancelReservation(rsv.getId(), driver);
        assertEquals(120, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        parkingSlotService.updateSlotStatus(slot.getId(), "OUT_OF_SERVICE", admin);
        assertEquals("OUT_OF_SERVICE", parkingSlotRepository.findById(slot.getId()).orElseThrow().getStatus());
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        parkingSlotService.updateSlotStatus(slot.getId(), "AVAILABLE", admin);
        assertEquals("AVAILABLE", parkingSlotRepository.findById(slot.getId()).orElseThrow().getStatus());
        assertEquals(120, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());
    }

    @Test
    void adminCannotOverrideOccupiedSlotOrActiveParkingSession() {
        String admin = createUser("adminocc@test.com", "ADMIN");
        String driver = createUser("userocc@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09AO0001", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");
        Long lotId = mainLot().getId();

        ParkingSessionRequest checkInReq = new ParkingSessionRequest();
        checkInReq.setVehicleId(car.getId());
        checkInReq.setParkingSlotId(slot.getId());
        ParkingSession session = parkingSessionService.checkIn(checkInReq, driver);
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        for (String target : new String[] { "AVAILABLE", "OUT_OF_SERVICE", "RESERVED" }) {
            RuntimeException ex = assertThrows(RuntimeException.class,
                    () -> parkingSlotService.updateSlotStatus(slot.getId(), target, admin));
            assertTrue(ex.getMessage().toLowerCase().contains("occupied"));
        }

        assertEquals("OCCUPIED", parkingSlotRepository.findById(slot.getId()).orElseThrow().getStatus());
        assertEquals("ACTIVE", parkingSessionRepository.findById(session.getId()).orElseThrow().getStatus());
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());
    }

    @Test
    void adminCanReleaseReservedSlotOnceReservationHasExpired() {
        String admin = createUser("adminexp@test.com", "ADMIN");
        String driver = createUser("userexp@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09AE0001", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");
        Long lotId = mainLot().getId();

        ReservationRequest rsvReq = new ReservationRequest();
        rsvReq.setVehicleId(car.getId());
        rsvReq.setParkingSlotId(slot.getId());
        rsvReq.setStartTime(LocalDateTime.now().plusMinutes(1).format(ISO));
        rsvReq.setEndTime(LocalDateTime.now().plusHours(1).format(ISO));
        Reservation rsv = reservationService.createReservation(rsvReq, driver);
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        rsv.setStartTime(LocalDateTime.now().minusHours(2));
        rsv.setEndTime(LocalDateTime.now().minusMinutes(5));
        reservationRepository.save(rsv);

        ParkingSlot updated = parkingSlotService.updateSlotStatus(slot.getId(), "AVAILABLE", admin);
        assertEquals("AVAILABLE", updated.getStatus());
        assertEquals("EXPIRED", reservationRepository.findById(rsv.getId()).orElseThrow().getStatus());
        assertEquals(120, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());
    }

    @Test
    void concurrentReservationCancelAndAdminStatusUpdatePreserveIntegrity() throws Exception {
        String admin = createUser("adminrace@test.com", "ADMIN");
        String driver = createUser("userrace@test.com", "USER");
        Vehicle car = createVehicle(driver, "TS09CR0001", "CAR");
        ParkingSlot slot = parkingSlotService.findCompatibleSlot("CAR", "P1");
        Long lotId = mainLot().getId();

        ReservationRequest rsvReq = new ReservationRequest();
        rsvReq.setVehicleId(car.getId());
        rsvReq.setParkingSlotId(slot.getId());
        rsvReq.setStartTime(LocalDateTime.now().plusMinutes(5).format(ISO));
        rsvReq.setEndTime(LocalDateTime.now().plusHours(2).format(ISO));
        Reservation rsv = reservationService.createReservation(rsvReq, driver);
        assertEquals(119, parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Future<Boolean> cancelFuture = pool.submit(() -> {
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            reservationService.cancelReservation(rsv.getId(), driver);
            return true;
        });

        Future<Boolean> adminFuture = pool.submit(() -> {
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            try {
                parkingSlotService.updateSlotStatus(slot.getId(), "OUT_OF_SERVICE", admin);
                return true;
            } catch (RuntimeException ex) {
                return false;
            }
        });

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        assertTrue(cancelFuture.get(10, TimeUnit.SECONDS));
        boolean adminSucceeded = adminFuture.get(10, TimeUnit.SECONDS);
        pool.shutdown();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals("CANCELLED", reservationRepository.findById(rsv.getId()).orElseThrow().getStatus());
        String finalSlotStatus = parkingSlotRepository.findById(slot.getId()).orElseThrow().getStatus();
        int finalAvailable = parkingLotRepository.findById(lotId).orElseThrow().getAvailableSlots();

        if (adminSucceeded) {
            // Cancellation ran first (slot -> AVAILABLE, 120), then admin blocked it (OUT_OF_SERVICE, 119).
            assertEquals("OUT_OF_SERVICE", finalSlotStatus);
            assertEquals(119, finalAvailable);
        } else {
            // Admin ran first while CONFIRMED reservation existed (rejected), then cancel freed slot (AVAILABLE, 120).
            assertEquals("AVAILABLE", finalSlotStatus);
            assertEquals(120, finalAvailable);
        }
    }
}
