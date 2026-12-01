package vn.rikkei.cinemabox;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import vn.rikkei.cinemabox.customer.CustomerRepository;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ApiAndSqlTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private CustomerRepository customerRepository;

    @Test
    void getBookingDetailSuccess() throws Exception {
        mvc.perform(get("/api/bookings/3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(3))
                .andExpect(jsonPath("$.customerName").value("Nguyễn Văn An"))
                .andExpect(jsonPath("$.movieTitle").value("Hành Tinh Cát Đỏ"))
                .andExpect(jsonPath("$.startTime").value("2026-12-04T20:30:00"))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(180000))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void getBookingDetailNotFound() throws Exception {
        mvc.perform(get("/api/bookings/9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/api/bookings/9999"));
    }

    @Test
    void getCustomerByIdSuccessAndNotFound() throws Exception {
        mvc.perform(get("/api/customers/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.fullName").value("Nguyễn Văn An"))
                .andExpect(jsonPath("$.email").value("an.nguyen@example.com"))
                .andExpect(jsonPath("$.memberLevel").value("GOLD"));

        mvc.perform(get("/api/customers/9999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void listCustomersPaginationAndBadParams() throws Exception {
        long total = customerRepository.count();

        mvc.perform(get("/api/customers?page=0&size=5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(5))
                .andExpect(jsonPath("$.totalElements").value(total))
                .andExpect(jsonPath("$.content.length()").value(5));

        mvc.perform(get("/api/customers?page=99&size=5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0))
                .andExpect(jsonPath("$.totalElements").value(total));

        mvc.perform(get("/api/customers?page=-1&size=5"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?page=0&size=0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?page=0&size=21"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));

        mvc.perform(get("/api/customers?page=abc&size=5"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("BAD_REQUEST"));
    }

    @Test
    void createCustomerSuccessValidationAndConflict() throws Exception {
        String validBody = """
                {
                  "fullName": "Trần Thị Thu",
                  "email": "thu.tran.test@example.com",
                  "phone": "0912345678"
                }
                """;
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fullName").value("Trần Thị Thu"))
                .andExpect(jsonPath("$.email").value("thu.tran.test@example.com"))
                .andExpect(jsonPath("$.phone").value("0912345678"))
                .andExpect(jsonPath("$.memberLevel").value("STANDARD"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());

        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("CONFLICT"));

        String invalidBody = """
                {
                  "fullName": "   ",
                  "email": "khong-hop-le",
                  "phone": "12345",
                  "memberLevel": "VIP"
                }
                """;
        mvc.perform(post("/api/customers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[*].field", hasItem("fullName")))
                .andExpect(jsonPath("$.details[*].field", hasItem("email")))
                .andExpect(jsonPath("$.details[*].field", hasItem("phone")))
                .andExpect(jsonPath("$.details[*].field", hasItem("memberLevel")));
    }

    @Test
    void unreadableBodiesReturnBadRequestWithoutChangingData() throws Exception {
        Long customersBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM customers", Long.class);
        Long bookingsBefore = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bookings", Long.class);
        Long seatsBefore = jdbcTemplate.queryForObject("SELECT SUM(available_seats) FROM showtimes", Long.class);
        for (String endpoint : List.of("/api/customers", "/api/bookings")) {
            for (String body : List.of("{", "", "null", "[]")) {
                mvc.perform(post(endpoint).contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.status").value(400))
                        .andExpect(jsonPath("$.error").value("BAD_REQUEST"))
                        .andExpect(jsonPath("$.message").isNotEmpty())
                        .andExpect(jsonPath("$.path").value(endpoint))
                        .andExpect(jsonPath("$.timestamp").isNotEmpty())
                        .andExpect(jsonPath("$.details").isEmpty());
            }
        }
        assertEquals(customersBefore, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM customers", Long.class));
        assertEquals(bookingsBefore, jdbcTemplate.queryForObject("SELECT COUNT(*) FROM bookings", Long.class));
        assertEquals(seatsBefore, jdbcTemplate.queryForObject("SELECT SUM(available_seats) FROM showtimes", Long.class));
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void roomStatisticsCountEachShowtimeOnce() throws Exception {
        // Một suất có hai lượt CONFIRMED và một lượt CANCELLED; một phòng chưa có suất.
        jdbcTemplate.update("INSERT INTO rooms (name, total_seats) VALUES ('Review sold room', 20), ('Review empty room', 20)");
        Long roomId = jdbcTemplate.queryForObject("SELECT id FROM rooms WHERE name = 'Review sold room'", Long.class);
        Long movieId = jdbcTemplate.queryForObject("SELECT MIN(id) FROM movies", Long.class);
        Long customerId = jdbcTemplate.queryForObject("SELECT MIN(id) FROM customers", Long.class);
        jdbcTemplate.update("INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) VALUES (?, ?, CURRENT_TIMESTAMP, 100000, 17)", movieId, roomId);
        Long showtimeId = jdbcTemplate.queryForObject("SELECT id FROM showtimes WHERE room_id = ?", Long.class, roomId);
        for (String bookingStatus : List.of("CONFIRMED", "CONFIRMED", "CANCELLED")) {
            jdbcTemplate.update("INSERT INTO bookings (customer_id, showtime_id, quantity, total_amount, status, payment_ref) VALUES (?, ?, 1, 100000, ?, 'REVIEW-PAY')", customerId, showtimeId, bookingStatus);
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(Files.readString(Path.of("sql/fresher/f2_doanh_thu_theo_phong.sql")));
        Map<String, Object> sold = rows.stream().filter(row -> "Review sold room".equals(row.get("room_name"))).findFirst().orElseThrow();
        Map<String, Object> empty = rows.stream().filter(row -> "Review empty room".equals(row.get("room_name"))).findFirst().orElseThrow();
        assertEquals(1L, ((Number) sold.get("so_suat")).longValue());
        assertEquals(200000L, ((Number) sold.get("doanh_thu")).longValue());
        assertEquals(0L, ((Number) empty.get("so_suat")).longValue());
        assertEquals(0L, ((Number) empty.get("doanh_thu")).longValue());
    }

    @Test
    void verifySqlQueriesAndPromotionsTable() throws Exception {
        String i1 = Files.readString(Path.of("sql/intern/i1_phim_dai.sql"));
        List<Map<String, Object>> r1 = jdbcTemplate.queryForList(i1);
        assertEquals(3, r1.size());
        assertEquals("Lời Hứa Năm Ấy", r1.get(0).get("title"));
        assertTrue(((Number) r1.get(0).get("duration_min")).intValue() >= 100);

        String i2 = Files.readString(Path.of("sql/intern/i2_suat_theo_gia.sql"));
        List<Map<String, Object>> r2 = jdbcTemplate.queryForList(i2);
        assertEquals(3, r2.size());
        assertEquals(110000L, ((Number) r2.get(0).get("price")).longValue());
        assertEquals("Phòng 3", r2.get(2).get("room_name"));

        String i3 = Files.readString(Path.of("sql/intern/i3_ve_da_huy.sql"));
        List<Map<String, Object>> r3 = jdbcTemplate.queryForList(i3);
        assertEquals(2, r3.size());
        assertEquals(8L, ((Number) r3.get(0).get("booking_id")).longValue());
        assertEquals(3L, ((Number) r3.get(1).get("booking_id")).longValue());

        String f2 = Files.readString(Path.of("sql/fresher/f2_doanh_thu_theo_phong.sql"));
        List<Map<String, Object>> rF2 = jdbcTemplate.queryForList(f2);
        assertEquals(4, rF2.size());
        for (Map<String, Object> row : rF2) {
            assertNotNull(row.get("doanh_thu"));
            assertNotNull(row.get("so_suat"));
        }

        String f3 = Files.readString(Path.of("sql/fresher/f3_phim_ban_chay.sql"));
        List<Map<String, Object>> rF3 = jdbcTemplate.queryForList(f3);
        assertTrue(rF3.size() >= 3);
        for (Map<String, Object> row : rF3) {
            assertTrue(((Number) row.get("so_luot_dat")).intValue() >= 2);
        }

        jdbcTemplate.execute("DROP TABLE IF EXISTS promotions");
        String f1 = Files.readString(Path.of("sql/fresher/f1_promotions.sql"));
        jdbcTemplate.execute(f1);

        try {
            jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "SALE20", 20, null, "2026-12-01", "2026-12-01");
            jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "MOVIE10", 10, 1L, "2026-12-01", "2026-12-31");

            assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "SALE20", 15, null, "2026-12-01", "2026-12-10"));

            assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "BAD0", 0, null, "2026-12-01", "2026-12-10"));

            assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "BAD51", 51, null, "2026-12-01", "2026-12-10"));

            assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "BADMOVIE", 10, 9999L, "2026-12-01", "2026-12-10"));

            assertThrows(DataAccessException.class, () -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "BADDATE", 10, null, "2026-12-10", "2026-12-01"));

            Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM promotions", Integer.class);
            assertEquals(2, count);
            assertTrue(jdbcTemplate.queryForObject(
                    "SELECT created_at FROM promotions WHERE code = 'SALE20'",
                    java.sql.Timestamp.class) != null);
            assertThatOrderIsDescending(r1);
        } finally {
            jdbcTemplate.execute("DROP TABLE IF EXISTS promotions");
        }
    }

    private void assertThatOrderIsDescending(List<Map<String, Object>> rows) {
        for (int i = 1; i < rows.size(); i++) {
            int prev = ((Number) rows.get(i - 1).get("duration_min")).intValue();
            int curr = ((Number) rows.get(i).get("duration_min")).intValue();
            assertTrue(prev >= curr);
        }
    }
}
