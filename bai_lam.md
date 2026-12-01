# Bài làm CinemaBox – Database + Backend

Họ tên:
Mã sinh viên:
Lớp:

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [ ] I1  - [ ] I2  - [ ] I3  - [ ] Endpoint GET /api/bookings/{id}
- [ ] F1  - [ ] F2  - [ ] F3  - [ ] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Em chọn khoá bi quan ở tầng cơ sở dữ liệu bằng `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`SELECT ... FOR UPDATE`) trên `ShowtimeRepository.findByIdForUpdate` kết hợp với ràng buộc `CHECK (available_seats >= 0)` trong `schema.sql`. Chọn cách này vì khi nhiều request cùng đặt một suất chiếu, các transaction sẽ xếp hàng chờ khoá bản ghi suất chiếu thay vì đọc cùng lúc số ghế cũ như khoá lạc quan (dễ gây lỗi hàng loạt và khó retry khi cổng thanh toán mất ~80ms). Đã kiểm chứng bằng các test đa luồng dùng `ExecutorService` và `CountDownLatch` trong `BookingConcurrencyTest` (20 luồng cùng đặt suất còn 8 ghế và 10 luồng vừa thành công vừa lỗi thanh toán), kết quả không bao giờ bán vượt số ghế và `available_seats` không bị âm.

### Cách bạn hoàn tác khi thanh toán lỗi

Trong `BookingService.create`, toàn bộ quá trình kiểm tra ghế, trừ `available_seats`, gọi `PaymentGateway.charge` và lưu `Booking` nằm trong một `@Transactional`. Khi cổng thanh toán từ chối và ném `PaymentFailedException` (là `RuntimeException`), Spring tự động rollback toàn bộ transaction nên `available_seats` được hoàn nguyên và không có bản ghi `bookings` trạng thái `CONFIRMED` nào được lưu; controller trả về `402 PAYMENT_FAILED`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

- Lớp `BookingConcurrencyTest`:
  - `createBookingStandardGoldValidationNotFoundAndNotEnoughSeats`: kiểm tra đặt vé hạng STANDARD, giảm 15% cho hạng GOLD, validate `quantity` (400), không tìm thấy suất chiếu (404), và hết ghế (409 `NOT_ENOUGH_SEATS`).
  - `rollbackWhenPaymentFails`: kiểm tra khi tổng tiền vượt 1.000.000đ gây `PaymentFailedException`, API trả 402 `PAYMENT_FAILED`, `available_seats` giữ nguyên và không phát sinh vé `CONFIRMED`.
  - `cancelBookingSuccessAndInvalidState`: kiểm tra `POST /api/bookings/{id}/cancel` chuyển vé sang `CANCELLED` và cộng lại ghế; huỷ lần 2 trả 409 `INVALID_STATE`; id không tồn tại trả 404.
  - `concurrentBookingsPreventOverselling`: cho 20 luồng đồng thời đặt cùng suất chiếu còn 8 ghế (mỗi lần 2 ghế), kiểm chứng đúng 4 request thành công (201), 16 request nhận 409 `NOT_ENOUGH_SEATS`, `available_seats` còn 0 và mọi vé `CONFIRMED` đều có `payment_ref`.
  - `concurrentBookingsWithMixedPaymentFailures`: cho 5 luồng hợp lệ và 5 luồng vượt hạn mức thanh toán cùng chạy vào suất chiếu còn 25 ghế, kiểm chứng cả 5 luồng hợp lệ đều đặt được (201) và `available_seats` về 0.
  - `concurrentBookingsMixedPaymentFailuresWithEnoughSeats`: cho 5 luồng hợp lệ và 5 luồng vượt hạn mức cùng chạy vào suất chiếu còn dư ghế (40 ghế), kiểm chứng 5 request trả 201, 5 request trả 402 `PAYMENT_FAILED` và còn đúng 20 ghế.
- Lớp `ApiAndSqlTest`: kiểm tra `GET /api/bookings/{id}`, API `/api/customers` và 6 file truy vấn/tạo bảng SQL.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Nhờ AI code chức năng đặt vé `POST /api/bookings` chống bán vượt số ghế khi nhiều người đặt cùng lúc và xử lý giảm giá 15% cho hạng GOLD. | AI viết `BookingController`, `CreateBookingRequest`, `BookingResponse`, `BookingService.create` dùng `@Lock(LockModeType.PESSIMISTIC_WRITE)` trên `ShowtimeRepository` và công thức `(totalAmount * 85) / 100`, kèm xử lý rollback bằng `@Transactional` khi `PaymentFailedException` xảy ra và bắt lỗi 402/409 ở `GlobalExceptionHandler`. | Em giữ giải pháp `PESSIMISTIC_WRITE` + `@Transactional` rollback (không dùng Optimistic Lock hay tách 2 transaction vì dễ gây retry/từ chối nhầm `409 NOT_ENOUGH_SEATS` khi có request lỗi thanh toán xen vào). Đã kiểm chứng bằng cách chạy `BookingConcurrencyTest` (20 luồng tranh 8 ghế và 10 luồng vừa thành công vừa lỗi thanh toán), không bị âm ghế hay đặt hụt đơn hợp lệ. |
| 2 | Nhờ AI làm thêm phần nâng cao: API huỷ vé `POST /api/bookings/{id}/cancel` và ràng buộc không âm ghế trong `schema.sql`. | AI viết `BookingService.cancel` khoá cả `Booking` và `Showtime` bằng `findByIdForUpdate` để tránh huỷ trùng 2 lần và lệch số ghế, và thêm `CHECK (available_seats >= 0)` trong `schema.sql`. | Em giữ toàn bộ code AI sinh cho phần huỷ vé và ràng buộc DB, kiểm tra lại không sửa tên bảng/cột có sẵn của `schema.sql` và giữ nguyên `FakePaymentGateway`, `TuKiemTraTest`. |
| 3 | Nhờ AI viết bộ test JUnit 5 trong `BookingConcurrencyTest` để kiểm chứng rollback thanh toán lỗi và chạy đồng thời nhiều luồng. | AI viết 6 test dùng `MockMvc`, `ExecutorService`, `CountDownLatch` và `JdbcTemplate`. Lúc chạy lần đầu test `concurrentBookingsWithMixedPaymentFailures` bị fail do AI assert cả 5 luồng vượt hạn mức đều trả 402 khi suất chiếu chỉ còn 25 ghế. | Em giữ khung test nhưng sửa lại phần assert: khi số ghế còn < 8 thì luồng đặt 8 ghế bị chặn `409 NOT_ENOUGH_SEATS` trước khi thanh toán nên sửa thành `fail402 + conflict409 == 5`, đồng thời thêm test `concurrentBookingsMixedPaymentFailuresWithEnoughSeats` trên suất 40 ghế để kiểm chứng đủ 5 lỗi 402. Sau khi sửa, chạy toàn bộ `gradle test` xanh 14/14 test. |
| 4 | Nhờ AI rà soát dự án theo đề và sửa hai lỗi được phát hiện ở SQL F2 và xử lý JSON không đọc được. | AI phát hiện JOIN bookings làm COUNT(s.id) đếm trùng suất có nhiều lượt đặt; đề xuất COUNT(DISTINCT s.id). AI cũng xác nhận bằng HTTP rằng body `{` trả 500 ở cả API khách hàng và đặt vé, rồi bổ sung handler HttpMessageNotReadableException trả 400 BAD_REQUEST. | Giữ hai thay đổi vì đúng yêu cầu đề. Bổ sung test roomStatisticsCountEachShowtimeOnce với một suất có hai lượt CONFIRMED, một lượt CANCELLED và phòng không có suất; xác nhận số suất bằng 1, doanh thu chỉ tính hai lượt CONFIRMED, phòng trống có số suất và doanh thu bằng 0. Bổ sung unreadableBodiesReturnBadRequestWithoutChangingData cho JSON hỏng, body rỗng, null và mảng ở cả hai API; kiểm tra ApiError và dữ liệu không đổi. Đổi tên test khách hàng cũ để phản ánh đúng nội dung kiểm tra. AI đã chạy lại gradlew.bat test --rerun-tasks: BUILD SUCCESSFUL, 16/16 test xanh. Các thay đổi này được thực hiện với AI trong phần Pha 2. |
