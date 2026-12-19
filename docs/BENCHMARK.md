# Đo tài nguyên

## Thiết bị thật

Mốc A trên ColorOS 15 API 35, trước khi cài hoặc mở Nhịp. Đo bằng ps, dumpsys meminfo theo PID, /proc/PID/status và stat qua cầu shell UID 2000. Shizuku 13.6.0.r1086.2650830c.

| Thành phần | PSS KiB | RSS KiB | Luồng |
|---|---:|---:|---:|
| Server Shizuku | 44 972 | 59 688 | 23 |
| Giao diện Shizuku | — | 66 800 | — |

RSS của server riêng tại hai thời điểm khác là 58 976 và 59 752 KiB. Hai mẫu stat cùng starttime tăng 5 tick ở 100 Hz, tức 50 ms CPU. Vì chính cầu lệnh dùng Shizuku, không dùng mẫu ngắn này để kết luận CPU nhàn rỗi. Các số trên là chi phí nền có sẵn. Chưa xác minh mục tiêu tăng thêm dưới 30 MiB PSS hay dưới 0,5% một lõi trên ColorOS.

## Cách đọc

- RSS gồm trang chia sẻ, cộng RSS có thể đếm trùng. PSS chia trang theo số tiến trình sử dụng. USS chỉ tính riêng tiến trình. RAM khả dụng trong giao diện lấy từ ActivityManager.MemoryInfo. Cached có thể được hệ thống thu hồi.
- CPU là chênh lệch utime + stime trên thời gian thực và CLK_TCK. 100% là một lõi. Loại mẫu đổi starttime. Không nội suy CPU, RSS, PSS hoặc luồng nếu /proc bị chặn.
- Chạy ví dụ `python3 scripts/measure.py B 600 > B.json` từ Linux có ADB vào máy thử. Lặp khi UI đóng, có 1, 10, 30 quy tắc, khi disable, tắt màn hình, chơi game và khi Probe khởi động lại. Script chỉ đọc, không tạo kịch bản. Chuẩn bị trạng thái bằng giao diện. Để so sánh chọn Shizuku Binder và Shizuku polling ở Cài đặt.
- Thu thập `adb shell dumpsys gfxinfo vn.nhip`, `adb shell dumpsys power` và `adb shell dumpsys batterystats vn.nhip` khi có quyền. Kiểm tra luồng bằng /proc/PID/status. Theo dõi số lệnh shell do Worker phát trong Cài đặt. Tránh vòng lấy mẫu ADB khi cần đo deep sleep thật, vì thao tác đo có thể đánh thức máy.
- Khi đo ở CI, các kịch bản D đến H có cả instrumentation trong tiến trình Nhịp. Mỗi kịch bản ngắn chỉ dùng phát hiện hồi quy. Khối lượng công việc G dùng tải CPU tổng hợp. F chỉ tắt màn hình khoảng 100 giây và có ADB hoạt động. Không suy rộng sang game, hiệu năng pin hoặc deep sleep thực.

## Đợt đo đầu tiên trên emulator API 35 x86_64

[Run 50465570274](https://github.com/Pelycutewatroi/NhipProcess/actions/runs/50465570274) đã hoàn tất DeviceTest và LoadTest. Kiểm tra sau cùng khi thay bản cài bằng chứng thư khác thất bại ở bước xác nhận cấp quyền. Do đó số đo này chỉ áp dụng cho bản debug trước tối ưu. Bảng cộng riêng hai tiến trình vn.nhip và vn.nhip:bridge. RSS cộng để so sánh, không diễn giải là bộ nhớ vật lý thực dùng. Số liệu thô tách cả server và giao diện Shizuku trong JSON.

| Cảnh | Mẫu | PSS đầu → cuối MiB | RSS cuối MiB | Luồng | CPU TB / đỉnh % |
|---|---:|---:|---:|---:|---:|
| B | 6 | 129.5 → 126.5 | 322.0 | 44 | 0.972 / 2.434 |
| C | 6 | 61.2 → 58.4 | 164.0 | 29 | 0.000 / 0.000 |
| D1 | 12 | 125.0 → 121.6 | 341.3 | 46 | 0.162 / 0.487 |
| D10 | 12 | 120.5 → 119.2 | 339.1 | 46 | 0.157 / 0.918 |
| D30 | 12 | 119.8 → 119.8 | 339.7 | 47 | 0.119 / 0.487 |
| P30 | 12 | 121.5 → 120.4 | 340.4 | 47 | 0.203 / 0.973 |
| E | 12 | 136.4 → 69.0 | 188.0 | 29 | 0.041 / 0.489 |
| F | 49 | 120.0 → 120.2 | 340.2 | 44 | 0.050 / 0.487 |
| G | 12 | 120.2 → 120.4 | 340.6 | 46 | 0.080 / 0.484 |
| H | 11 | 123.0 → 122.9 | 343.7 | 46 | 1.434 / 4.591 |

B mở UI không quy tắc. C về Home không quy tắc. D1, D10, D30 lần lượt theo dõi 1, 10 và 30 gói với observer và đối chiếu định kỳ. P30 ép polling. E chỉ vô hiệu hóa. F tắt màn hình. G tải CPU. H kích hoạt lại Probe 5 lần.

D30 cuối đợt gồm 61 203 KiB từ tiến trình ứng dụng và 61 505 KiB từ Worker. Worker gần bằng cả tiến trình chính. Chuyển đọc sang Binder của server sẵn có là hướng thử hợp lý. Ở P30 và D30, CPU trung bình đều thấp hơn 0,5% một lõi trong cửa sổ ngắn và chưa thể khẳng định mức ổn định dài hạn. Khi chỉ disable hoặc không có quy tắc, Worker biến mất, tiến trình chính vẫn có thể được Android cache. Không có bằng chứng rò rỉ hay không rò rỉ từ thời lượng ngắn này.

H ghi nhận cờ stopped trong 4/5 cửa sổ quan sát khoảng 7 giây, lần thứ năm chưa dừng. Cooldown và backoff chủ động giảm tần suất. Ba lần đầu được quan sát sau 1 022, 1 030 và 1 135 ms, lần bốn sau 6 301 ms. Phép thử chờ 1 giây rồi mới kiểm tra, không dùng các số đó làm độ trễ chính xác của observer. Nhật ký AUTO có tác vụ dừng và xác minh 136–550 ms. Bộ đếm Worker ở đầu D30 là 66, từ P30 tới H là 67, có cả các đợt tạo quy tắc và mở giao diện. Không phải bộ đếm mọi tiến trình con trên thiết bị.

Khi cuộn, gfxinfo ghi nhận 76/137 khung hình jank (55,47%), p50 44 ms, p95 77 ms, p99 89 ms. Số đo từ trình kết xuất emulator, chưa đạt mục tiêu mượt. Thử nghiệm tiếp theo giảm gắn lại view nặng, hoãn icon trong lúc cuộn nhanh và để tiến trình native trong bộ lọc riêng. Tập hàng nhìn thấy thay đổi, vì vậy không quy riêng chênh lệch cho tối ưu vẽ.

## Release API 35 trong đợt đo sau

Khi mở UI bản release R8 không có quy tắc, tổng PSS của Nhịp và bridge từ 79,3 xuống 77,3 MiB, tổng RSS cuối 227,7 MiB, 46 luồng, CPU trung bình 2,359% và đỉnh 4,610% của một lõi trong 6 mẫu. Đây là lúc UI hiển thị và cập nhật danh sách. Không đánh đồng với CPU idle nền. Không có dữ liệu release chạy 30 gói trên ColorOS.

## Kết quả cuối trên emulator API 35

[Run 50467136011](https://github.com/Pelycutewatroi/NhipProcess/actions/runs/50467136011) hoàn tất cả ba job. Cùng cách cộng theo tiến trình và cửa sổ đo ngắn như lần đầu.

| Cảnh | Mẫu | PSS đầu → cuối MiB | RSS cuối MiB | Luồng | CPU TB / đỉnh % |
|---|---:|---:|---:|---:|---:|
| B | 6 | 135.4 → 141.6 | 340.0 | 45 | 1.356 / 2.876 |
| C | 6 | 79.6 → 70.4 | 175.7 | 30 | 0.080 / 0.483 |
| D1 | 12 | 72.5 → 69.3 | 187.6 | 34 | 0.160 / 0.482 |
| D10 | 12 | 72.7 → 70.4 | 188.8 | 33 | 0.161 / 0.482 |
| D30 | 12 | 73.9 → 70.2 | 188.7 | 34 | 0.201 / 0.483 |
| P30 | 12 | 70.7 → 70.9 | 189.5 | 35 | 0.201 / 0.483 |
| E | 12 | 164.0 → 67.0 | 184.7 | 33 | 0.080 / 0.483 |
| F | 49 | 70.4 → 70.5 | 189.4 | 33 | 0.089 / 0.483 |
| G | 12 | 70.1 → 70.1 | 188.9 | 33 | 0.000 / 0.000 |
| H | 12 | 73.3 → 70.3 | 190.7 | 34 | 1.819 / 6.273 |

D30 dùng Direct Binder, không còn tiến trình bridge trong mẫu cuối. Tổng PSS cuối giảm từ 119,8 còn 70,2 MiB, khoảng 41%. Vẫn cao hơn mục tiêu 30 MiB khi tính toàn bộ Nhịp trong bản debug có instrumentation. Riêng mức tăng so với C không phân biệt được khỏi dao động giữa hai mẫu. CPU trung bình D30 khoảng 0,20% một lõi. Nhãn tại thời điểm bắt đầu D1, D10, D30 và P30 đều là Polling, dù đăng ký observer đã thành công trong DeviceTest và nhãn Binder xuất hiện ở F, G và H. Không dùng D30 so với P30 của đợt cuối để kết luận observer nhanh hơn. G không ghi nhận tick trong cửa sổ lấy mẫu, không suy ra chi phí bằng không.

H dừng 4/5 trong cửa sổ đo. Các thời gian quan sát lần lượt 1 082, 1 161, 1 058, 6 243 ms và chưa dừng ở 7 087 ms. Không đảm bảo dừng tức thời khi có backoff. Không có bằng chứng đo độ trễ callback riêng biệt.

Kết quả cuộn xấu hơn đợt đầu trên emulator. 76/91 khung hình jank (83,52%), p50 53 ms, p95 117 ms và p99 150 ms. UI mở ở B cũng sử dụng nhiều PSS hơn. Việc giảm bộ nhớ nền có bằng chứng, việc cải thiện cuộn chưa đạt. Cần đo lại trên màn hình và GPU thật trước khi kết luận mức ảnh hưởng tới người dùng. Các tệp power là ảnh chụp trạng thái, không chứng minh số lần đánh thức trong cả phiên.
