package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class BookingConcurrencyTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void createBookingStandardGoldValidationNotFoundAndNotEnoughSeats() throws Exception {
        String standardBody = """
                { "customerId": 2, "showtimeId": 9, "quantity": 2 }
                """;
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(standardBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(2))
                .andExpect(jsonPath("$.showtimeId").value(9))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(160000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").isNotEmpty());

        String goldBody = """
                { "customerId": 1, "showtimeId": 9, "quantity": 2 }
                """;
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(goldBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(136000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        Integer seatsLeft = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 9", Integer.class);
        assertEquals(96, seatsLeft);

        String invalidQty = """
                { "customerId": 2, "showtimeId": 9, "quantity": 9 }
                """;
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidQty))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        String missingShowtime = """
                { "customerId": 2, "showtimeId": 9999, "quantity": 1 }
                """;
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(missingShowtime))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        String soldOutShowtime = """
                { "customerId": 2, "showtimeId": 10, "quantity": 1 }
                """;
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(soldOutShowtime))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));
    }

    @Test
    void rollbackWhenPaymentFails() throws Exception {
        Integer seatsBefore = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 14", Integer.class);
        Integer confirmedBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = 14 AND status = 'CONFIRMED'", Integer.class);

        String overLimitBody = """
                { "customerId": 2, "showtimeId": 14, "quantity": 5 }
                """;
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(overLimitBody))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        Integer seatsAfter = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 14", Integer.class);
        Integer confirmedAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = 14 AND status = 'CONFIRMED'", Integer.class);

        assertEquals(seatsBefore, seatsAfter);
        assertEquals(confirmedBefore, confirmedAfter);
    }

    @Test
    void cancelBookingSuccessAndInvalidState() throws Exception {
        String body = """
                { "customerId": 2, "showtimeId": 8, "quantity": 2 }
                """;
        MvcResult createResult = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode created = objectMapper.readTree(createResult.getResponse().getContentAsString());
        long bookingId = created.get("id").asLong();

        Integer seatsAfterCreate = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 8", Integer.class);
        assertEquals(68, seatsAfterCreate);

        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        Integer seatsAfterCancel = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 8", Integer.class);
        assertEquals(70, seatsAfterCancel);

        mvc.perform(post("/api/bookings/" + bookingId + "/cancel"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        mvc.perform(post("/api/bookings/9999/cancel"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void concurrentBookingsPreventOverselling() throws Exception {
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        String body = """
                { "customerId": 2, "showtimeId": 7, "quantity": 2 }
                """;

        for (int i = 0; i < threads; i++) {
            Callable<Integer> task = () -> {
                ready.countDown();
                start.await();
                MvcResult res = mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn();
                return res.getResponse().getStatus();
            };
            futures.add(pool.submit(task));
        }

        ready.await();
        start.countDown();

        int createdCount = 0;
        int conflictCount = 0;
        for (Future<Integer> f : futures) {
            int statusCode = f.get();
            if (statusCode == 201) {
                createdCount++;
            } else if (statusCode == 409) {
                conflictCount++;
            }
        }
        pool.shutdown();

        assertEquals(4, createdCount);
        assertEquals(16, conflictCount);

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 7", Integer.class);
        assertEquals(0, remaining);

        Integer missingPaymentRef = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = 7 AND status = 'CONFIRMED' AND payment_ref IS NULL",
                Integer.class);
        assertEquals(0, missingPaymentRef);
    }

    @Test
    void concurrentBookingsWithMixedPaymentFailures() throws Exception {
        int validThreads = 5;
        int failThreads = 5;
        int totalThreads = validThreads + failThreads;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        String validBody = """
                { "customerId": 2, "showtimeId": 11, "quantity": 5 }
                """;
        String failBody = """
                { "customerId": 2, "showtimeId": 11, "quantity": 8 }
                """;

        for (int i = 0; i < validThreads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validBody))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            }));
        }

        for (int i = 0; i < failThreads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(failBody))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            }));
        }

        ready.await();
        start.countDown();

        int ok201 = 0;
        int fail402 = 0;
        int conflict409 = 0;
        List<String> otherResponses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            int code = f.get();
            if (code == 201) {
                ok201++;
            } else if (code == 402) {
                fail402++;
            } else if (code == 409) {
                conflict409++;
            } else {
                otherResponses.add("status=" + code);
            }
        }
        pool.shutdown();

        assertEquals(List.of(), otherResponses);
        assertEquals(5, ok201);
        assertEquals(5, fail402 + conflict409);

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 11", Integer.class);
        assertNotNull(remaining);
        assertEquals(0, remaining);
    }

    @Test
    void concurrentBookingsMixedPaymentFailuresWithEnoughSeats() throws Exception {
        int validThreads = 5;
        int failThreads = 5;
        int totalThreads = validThreads + failThreads;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        String validBody = """
                { "customerId": 2, "showtimeId": 14, "quantity": 4 }
                """;
        String failBody = """
                { "customerId": 2, "showtimeId": 14, "quantity": 5 }
                """;

        for (int i = 0; i < validThreads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validBody))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            }));
        }

        for (int i = 0; i < failThreads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                return mvc.perform(post("/api/bookings")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(failBody))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            }));
        }

        ready.await();
        start.countDown();

        int ok201 = 0;
        int fail402 = 0;
        for (Future<Integer> f : futures) {
            int code = f.get();
            if (code == 201) {
                ok201++;
            } else if (code == 402) {
                fail402++;
            }
        }
        pool.shutdown();

        assertEquals(5, ok201);
        assertEquals(5, fail402);

        Integer remaining = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = 14", Integer.class);
        assertEquals(20, remaining);
    }
}
