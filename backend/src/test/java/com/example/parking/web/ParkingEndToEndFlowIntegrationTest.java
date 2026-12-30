package com.example.parking.web;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end backend API verification (signup, login, JWT auth,
 * vehicle CRUD, parking slots/levels, reservation booking/cancel,
 * check-in, billing/check-out, and parking history) against H2 in MySQL mode.
 */
@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:e2etest;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password=",
    "spring.jpa.hibernate.ddl-auto=create-drop",
    "app.jwt.secret=test-only-jwt-signing-secret-0123456789abcdef"
})
@AutoConfigureMockMvc
class ParkingEndToEndFlowIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void fullParkingLifecycleWorksEndToEnd() throws Exception {
        // 1. Unauthenticated access must be rejected with 401
        mockMvc.perform(get("/api/vehicles"))
                .andExpect(status().isUnauthorized());

        // 2. Signup
        mockMvc.perform(post("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "name": "E2E Driver",
                      "email": "e2e.driver@example.com",
                      "password": "TestPass123"
                    }
                    """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("e2e.driver@example.com"))
                .andExpect(jsonPath("$.role").value("USER"));

        // 3. Login & obtain JWT
        MvcResult loginRes = mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "email": "e2e.driver@example.com",
                      "password": "TestPass123"
                    }
                    """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        Map<String, Object> loginMap = JsonParserFactory.getJsonParser()
                .parseMap(loginRes.getResponse().getContentAsString());
        String token = (String) loginMap.get("token");
        assertNotNull(token);
        String bearer = "Bearer " + token;

        // 4. Current user profile
        mockMvc.perform(get("/api/users/me")
                .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("e2e.driver@example.com"))
                .andExpect(jsonPath("$.name").value("E2E Driver"));

        // 5. Vehicle CRUD (create, list, update, delete spare vehicle)
        MvcResult vehRes = mockMvc.perform(post("/api/vehicles")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vehicleNumber": "TS09AB1234",
                      "vehicleType": "CAR",
                      "brand": "Hyundai",
                      "model": "Creta"
                    }
                    """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vehicleNumber").value("TS09AB1234"))
                .andReturn();

        long vehicleId = ((Number) JsonParserFactory.getJsonParser()
                .parseMap(vehRes.getResponse().getContentAsString())
                .get("id")).longValue();

        mockMvc.perform(put("/api/vehicles/" + vehicleId)
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vehicleNumber": "TS09AB1234",
                      "vehicleType": "CAR",
                      "brand": "Hyundai",
                      "model": "i20"
                    }
                    """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.model").value("i20"));

        MvcResult spareRes = mockMvc.perform(post("/api/vehicles")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vehicleNumber": "KA01XY9999",
                      "vehicleType": "TWO_WHEELER",
                      "brand": "Honda",
                      "model": "Activa"
                    }
                    """))
                .andExpect(status().isOk())
                .andReturn();

        long spareId = ((Number) JsonParserFactory.getJsonParser()
                .parseMap(spareRes.getResponse().getContentAsString())
                .get("id")).longValue();

        mockMvc.perform(delete("/api/vehicles/" + spareId)
                .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/vehicles")
                .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // 6. Seeded lots, levels, availability, and compatible slot lookup
        mockMvc.perform(get("/api/parking-lots")
                .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(greaterThanOrEqualTo(1)));

        mockMvc.perform(get("/api/parking-levels")
                .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));

        mockMvc.perform(get("/api/parking-slots/availability")
                .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(120))
                .andExpect(jsonPath("$.available").value(120));

        MvcResult slotRes = mockMvc.perform(get("/api/parking-slots/find")
                .param("vehicleType", "CAR")
                .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value("MEDIUM"))
                .andExpect(jsonPath("$.status").value("AVAILABLE"))
                .andReturn();

        long slotId = ((Number) JsonParserFactory.getJsonParser()
                .parseMap(slotRes.getResponse().getContentAsString())
                .get("id")).longValue();

        // 7. Reservation creation & cancellation
        DateTimeFormatter iso = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
        String start = LocalDateTime.now().plusMinutes(5).format(iso);
        String end = LocalDateTime.now().plusHours(2).format(iso);

        MvcResult rsvRes = mockMvc.perform(post("/api/reservations")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vehicleId": %d,
                      "parkingSlotId": %d,
                      "startTime": "%s",
                      "endTime": "%s"
                    }
                    """.formatted(vehicleId, slotId, start, end)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.reference", startsWith("RSV-")))
                .andReturn();

        long rsvId = ((Number) JsonParserFactory.getJsonParser()
                .parseMap(rsvRes.getResponse().getContentAsString())
                .get("id")).longValue();

        mockMvc.perform(post("/api/reservations/" + rsvId + "/cancel")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // 8. Check-in & double check-in guard
        MvcResult sessionRes = mockMvc.perform(post("/api/parking-sessions/check-in")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vehicleId": %d,
                      "parkingSlotId": %d
                    }
                    """.formatted(vehicleId, slotId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.paymentStatus").value("PENDING"))
                .andReturn();

        long sessionId = ((Number) JsonParserFactory.getJsonParser()
                .parseMap(sessionRes.getResponse().getContentAsString())
                .get("id")).longValue();

        mockMvc.perform(post("/api/parking-sessions/check-in")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "vehicleId": %d,
                      "parkingSlotId": %d
                    }
                    """.formatted(vehicleId, slotId)))
                .andExpect(status().isBadRequest());

        // 9. Billing validation & check-out
        mockMvc.perform(post("/api/parking-sessions/" + sessionId + "/check-out")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "paymentMethod": "INVALID"
                    }
                    """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/parking-sessions/" + sessionId + "/check-out")
                .header(HttpHeaders.AUTHORIZATION, bearer)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                    {
                      "paymentMethod": "UPI"
                    }
                    """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.paymentMethod").value("UPI"))
                .andExpect(jsonPath("$.paymentReference", startsWith("PAY-")))
                .andExpect(jsonPath("$.fee").value(20));

        // 10. Parking history & restored availability
        mockMvc.perform(get("/api/parking-sessions")
                .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].status").value("COMPLETED"));

        mockMvc.perform(get("/api/parking-slots/availability")
                .header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(120));
    }
}
