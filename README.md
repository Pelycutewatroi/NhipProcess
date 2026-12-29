# Task Manager · Quản lý tiến trình Android

Task Manager quản lý ứng dụng của **user đang chạy Task Manager** bằng Shizuku ở UID 2000. Mục tiêu là ColorOS 15, Android 15 và Shizuku 13.6.0. Min SDK 30, target SDK 35. Tiếng Việt mặc định, đổi sang tiếng Anh trong Cài đặt. Ứng dụng không yêu cầu Internet, root hay Accessibility Service.

## Bắt đầu

1. Cài bản release có chữ ký. Cài Shizuku chính thức, khởi động bằng ADB hoặc gỡ lỗi không dây theo [hướng dẫn Shizuku](https://shizuku.rikka.app/guide/setup/).
2. Mở Task Manager, chạm dòng kết nối để xin quyền. Kiểm tra dòng UID 2000. Xem các quyền shell, khả năng liệt kê FGS và chu kỳ quét trong Cài đặt. Nếu bị từ chối vĩnh viễn, xem danh sách ứng dụng đã ủy quyền bên Shizuku.
3. Trong **Tiến trình**, chạm một hàng để xem các PID và hành động. Nhấn giữ tên gói để sao chép. Dùng **Chọn** rồi **Thao tác** để xử lý nhiều gói.
4. Chọn **Có quy tắc** để xem hoặc khôi phục các gói đã thay đổi, kể cả khi ứng dụng đã dừng. Xuất bản sao trong Cài đặt sau mỗi đợt thay đổi và lưu ở nơi riêng tư.
5. Đọc [cách khôi phục](docs/RECOVERY.md) trước khi vô hiệu hóa. **Khôi phục trước khi gỡ Task Manager hay xóa dữ liệu của Task Manager.**

## Danh sách tiến trình

Mặc định chỉ hiện ứng dụng bên thứ ba có tiến trình nền hoặc dịch vụ tiền cảnh (FGS). Ứng dụng đang hiển thị trên màn hình, chỉ còn trong bộ nhớ đệm, không có PID hoặc thiếu dữ liệu để phân loại đều bị ẩn.

- Kéo xuống ở đầu danh sách rồi thả để đọc lại dữ liệu, kể cả khi không có kết quả. Vòng tròn quay trong lúc đọc. Từ khóa, kiểu sắp xếp và bộ lọc được giữ nguyên. Sau mỗi thao tác thay đổi trạng thái, ứng dụng tự đọc lại ngay.
- Chạm **Lọc** (hình phễu) để chọn loại ứng dụng, hoạt động, trạng thái bật hoặc buộc dừng, số tiến trình, UID, tiến trình cô lập, quy tắc, RSS và CPU. Chọn nhiều mục trong cùng nhóm để mở rộng kết quả. **Áp dụng** lưu lựa chọn. Dùng **Mặc định** rồi **Áp dụng** để trở về danh sách nền.
- **Có PID** hiển thị cả ứng dụng có tiến trình chưa rõ trạng thái. **Tất cả** bao gồm cả gói chưa chạy, tiến trình native và gói đã gỡ còn quy tắc.
- RSS cộng theo các PID đã đo được và có thể đếm trùng trang dùng chung. Dấu ≥ báo còn thiếu số đo của một số PID. Dấu — báo chưa có số đo.

| Hành động | Tác dụng | Giới hạn |
|---|---|---|
| Dừng một lần | Force-stop, đối chiếu FLAG_STOPPED và tiến trình, có thể mở lại | Android 15 hủy PendingIntent, widget có thể tạm ngừng |
| Hạn chế nền | Lưu mode rồi đặt hai AppOps nền thành ignore | Một số đường khởi chạy vẫn hoạt động. Chặn khi gặp override theo UID hoặc mode lạ |
| Tự dừng | Dừng ngay, rồi theo dõi. Chọn cho phép mở và dừng sau khi rời hoặc chặn cả lần mở thủ công | Có độ trễ. Phụ thuộc Shizuku, thông báo, monitor và dữ liệu FGS |
| Vô hiệu hóa | DISABLED_USER cho user hiện tại. Không xóa dữ liệu, không cần monitor | Không mở được, icon có thể mất, thông báo, đồng bộ, báo thức và ứng dụng phụ thuộc có thể bị ảnh hưởng |

Tạm mở khóa chỉ áp dụng cho quy tắc tự dừng. Thời gian chờ mặc định 15 giây, cooldown 30 giây và mở khóa 10 phút, có thể đổi trong hộp xác nhận. Tạm dừng toàn bộ giữ quy tắc. Tắt toàn bộ xóa quy tắc tự động và giữ trạng thái AppOps cùng enabled. Mở lại Task Manager và nhấn tiếp tục nếu đã tạm dừng.

## Quyền và phạm vi

- Task Manager cho phép chọn cả gói hệ thống, ứng dụng đang chạy dịch vụ và gói dùng chung UID. Hộp xác nhận cảnh báo rủi ro. Dừng hoặc vô hiệu hóa dịch vụ thiết yếu có thể làm gián đoạn cuộc gọi, mất kết nối Shizuku hoặc khiến máy mất ổn định. Không thử trên ứng dụng thiết yếu.
- Chỉ thao tác với gói xác định được của người dùng hiện tại. Android hoặc ROM có thể từ chối lệnh. Các hàng không xác định được gói chỉ dùng để xem. Ứng dụng không giết PID riêng lẻ.
- Tự dừng phụ thuộc dữ liệu tiến trình đáng tin cậy và giám sát đang chạy. Khi chỉ có dữ liệu ps, chọn **Có PID** để xem các tiến trình chưa phân loại.
- Sau khi khởi động lại điện thoại, kiểm tra Shizuku rồi mở Task Manager. Nếu ColorOS thu hồi quyền, dừng dịch vụ hoặc hạn chế nền, theo dõi có thể gián đoạn. Kiểm tra quyền chạy nền và mục tối ưu pin cho cả hai ứng dụng. Đọc phần ColorOS trong hướng dẫn chính thức nếu Permission Monitoring giới hạn shell. Task Manager không tự sửa thiết lập này.
- Xem [kiến trúc](docs/ARCHITECTURE.md), [Rish và khôi phục](docs/RECOVERY.md), [kiểm thử](docs/TESTS.md) và [benchmark](docs/BENCHMARK.md).

## Build trên Linux hoặc GitHub Actions

Workflow Android dùng JDK 17, Gradle 8.11.1, AGP 8.9.2, Kotlin 2.1.21, Android SDK 35 và Shizuku API 13.1.5. Chạy workflow trên main hoặc dùng môi trường Linux có SDK.

```sh
gradle :app:dependencies --configuration releaseRuntimeClasspath
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :probe:assembleDebug :app:assembleRelease
```

CI kiểm tra cây phụ thuộc, phiên bản snapshot và lỗi phân giải, lint, kiểm thử, CRC và giới hạn kích thước 16 MB từng APK. Kiểm tra này không thay thế kiểm toán lỗ hổng thư viện. Artifact apk gồm APK debug, test, probe và release R8 chưa ký. Bản cài đặt phát hành phải được ký bằng khóa riêng bên ngoài repository.

```sh
sha256sum -c SHA256SUMS
apksigner sign --ks /secure/location/key.p12 --out Task-Manager.apk app-release-unsigned.apk
apksigner verify --verbose --print-certs Task-Manager.apk
sha256sum Task-Manager.apk
```

Không cài debug đè lên release vì hai chứng thư khác nhau. Không tải keystore, dữ liệu điện thoại, log thật hoặc tệp recovery lên repo công khai.

## Task Manager 1.0.2

[GitHub Actions](https://github.com/Pelycutewatroi/NhipProcess/actions/runs/50471333881) build từ [121aa0e](https://github.com/Pelycutewatroi/NhipProcess/commit/121aa0e11e18c61099e2d272c0c8884c0bebd941). Bản phát hành dùng lại tên gói và chứng thư của 1.0.1.

- Tệp đã ký là `Task-Manager-1.0.2.apk`.
- SHA-256 của APK đã ký là `4cd47ac3f584abb1400eb814596299a6338b8eeb106c26615201cf77a5f24942`.
- Có 14 kiểm thử JVM đạt. Lint ghi nhận 0 lỗi và 48 cảnh báo.

## Task Manager 1.0.1

[GitHub Actions của bản 1.0.1](https://github.com/Pelycutewatroi/NhipProcess/actions/runs/50468921661) dùng commit [7cb7df6](https://github.com/Pelycutewatroi/NhipProcess/commit/7cb7df632b81bf4f8a25087941253734f1fcb9e7). Bản này đổi tên trên launcher, tiêu đề, thông báo và tệp khôi phục. Giữ nguyên package `vn.nhip` và chứng thư để cập nhật từ bản release 1.0.0 mà không cần gỡ ứng dụng.

- Tệp bàn giao đã ký là `Task-Manager-1.0.1.apk`.
- SHA-256 của APK đã ký là `8a7a00fec5a12c52150e0ceb3b99d7f9f04d3e912840bfc6acf71ec0d1246413`.
- SHA-256 của chứng thư là `cde5d6368024b3f2776ff8988e006e219b2e097ad5c4f5eca9c9fab20912dd1c`.

Các báo cáo benchmark phiên bản 1.0.0 giữ nguyên tên và số liệu tại thời điểm đo.
