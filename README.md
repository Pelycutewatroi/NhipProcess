# Task Manager · Quản lý tiến trình Android

Task Manager quản lý ứng dụng của **user đang chạy Task Manager** bằng Shizuku ở UID 2000. Mục tiêu là ColorOS 15, Android 15 và Shizuku 13.6.0. Min SDK 30, target SDK 35. Tiếng Việt mặc định, đổi sang tiếng Anh trong Cài đặt. Ứng dụng không yêu cầu Internet, root hay Accessibility Service.

## Bắt đầu

1. Cài bản release có chữ ký. Cài Shizuku chính thức, khởi động bằng ADB hoặc gỡ lỗi không dây theo [hướng dẫn Shizuku](https://shizuku.rikka.app/guide/setup/).
2. Mở Task Manager, chạm dòng kết nối để xin quyền. Kiểm tra dòng UID 2000. Xem các quyền shell, khả năng liệt kê FGS và chu kỳ quét trong Cài đặt. Nếu bị từ chối vĩnh viễn, xem danh sách ứng dụng đã ủy quyền bên Shizuku.
3. Bắt đầu bằng ứng dụng thử **Task Manager Probe**. Trong Tiến trình tìm `vn.probe`, chạm hàng để xem PID và hành động. Nhấn giữ tên gói để sao chép. Chọn bộ lọc Native / chưa rõ để xem các tiến trình ngoài gói. Tại Chọn, đánh dấu từng gói rồi dùng Thao tác. Khi sắp theo RAM hoặc CPU, chọn lại cách xếp để cập nhật thứ tự.
4. Trong Quy tắc, xem các gói bị khóa, khôi phục từng gói hoặc tất cả. Xuất bản sao trong Cài đặt sau mỗi đợt thay đổi. Tệp có danh sách ứng dụng, UID và thông tin định danh. Lưu ở nơi riêng tư.
5. Đọc [cách khôi phục](docs/RECOVERY.md) trước khi vô hiệu hóa. **Khôi phục trước khi gỡ Task Manager hay xóa dữ liệu của Task Manager.**

| Hành động | Tác dụng | Giới hạn |
|---|---|---|
| Dừng một lần | Force-stop, đối chiếu FLAG_STOPPED và tiến trình, có thể mở lại | Android 15 hủy PendingIntent, widget có thể tạm ngừng |
| Hạn chế nền | Lưu mode rồi đặt hai AppOps nền thành ignore | Một số đường khởi chạy vẫn hoạt động. Chặn khi gặp override theo UID hoặc mode lạ |
| Tự dừng | Dừng ngay, rồi theo dõi. Chọn cho phép mở và dừng sau khi rời hoặc chặn cả lần mở thủ công | Có độ trễ. Phụ thuộc Shizuku, thông báo, monitor và dữ liệu FGS |
| Vô hiệu hóa | DISABLED_USER cho user hiện tại. Không xóa dữ liệu, không cần monitor | Không mở được, icon có thể mất, thông báo, đồng bộ, báo thức và ứng dụng phụ thuộc có thể bị ảnh hưởng |

Tạm mở khóa chỉ áp dụng cho quy tắc tự dừng. Thời gian chờ mặc định 15 giây, cooldown 30 giây và mở khóa 10 phút, có thể đổi trong hộp xác nhận. Tạm dừng toàn bộ giữ quy tắc. Tắt toàn bộ xóa quy tắc tự động và giữ trạng thái AppOps cùng enabled. Mở lại Task Manager và nhấn tiếp tục nếu đã tạm dừng.

## Quyền và phạm vi

- Gói hệ thống, cả bản đã cập nhật, đều chỉ đọc. Không có công tắc bỏ qua bảo vệ. Shared UID, UID đặc quyền, trình quản lý, launcher, IME, quản trị viên, dịch vụ bảo mật và các gói có vai trò nhạy cảm bị chặn. Bảo vệ thận trọng có thể chặn cả ứng dụng không hoạt động.
- Không giết PID riêng lẻ. Không có thao tác cho tất cả user. Các hàng có dấu # hoặc UID khác chỉ dùng để chẩn đoán. Nếu không đo được, giao diện dùng dấu — hoặc ?.
- Khi đang phát nhạc, gọi điện hoặc phát hiện foreground service trên mục tiêu, Task Manager từ chối dừng. Nếu không xác minh được FGS, tự dừng bị ngưng. Các hoạt động đặc thù OEM có thể không được Android báo đầy đủ. Tránh chọn ứng dụng đang truyền dữ liệu hoặc điều hướng.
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

## Task Manager 1.0.1

[GitHub Actions của bản 1.0.1](https://github.com/Pelycutewatroi/NhipProcess/actions/runs/50468921661) dùng commit [7cb7df6](https://github.com/Pelycutewatroi/NhipProcess/commit/7cb7df632b81bf4f8a25087941253734f1fcb9e7). Bản này đổi tên trên launcher, tiêu đề, thông báo và tệp khôi phục. Giữ nguyên package `vn.nhip` và chứng thư để cập nhật từ bản release 1.0.0 mà không cần gỡ ứng dụng.

- Tệp bàn giao đã ký là `Task-Manager-1.0.1.apk`.
- SHA-256 của APK đã ký là `8a7a00fec5a12c52150e0ceb3b99d7f9f04d3e912840bfc6acf71ec0d1246413`.
- SHA-256 của chứng thư là `cde5d6368024b3f2776ff8988e006e219b2e097ad5c4f5eca9c9fab20912dd1c`.

Các báo cáo benchmark phiên bản 1.0.0 giữ nguyên tên và số liệu tại thời điểm đo.

## Giao diện 2.0.0

- Ba chế độ xem **Đang chạy · Đã dừng · Quy tắc** chỉ là khung nhìn tạm, không ghi đè bộ lọc đã lưu. Nút Back đưa về Đang chạy.
- Bộ lọc tùy chỉnh được giữ lại khi áp dụng mặc định: dùng **Hoàn tác** hoặc **Cấu hình của tôi** trong bảng lọc.
- Chuyển động dùng lò xo (`androidx.dynamicanimation`): viên chỉ báo co giãn theo tab, nút nhún khi chạm, bảng lọc mở tỏa từ nút, thẻ chi tiết bung từ hàng, menu thả từ điểm neo, hộp xác nhận bật lên. Tôn trọng thiết lập tắt hoạt ảnh của hệ thống.
- Theme sáng và tối đen-xám, nền mờ sau cửa sổ trên thiết bị hỗ trợ. Font Be Vietnam Pro, giấy phép OFL tại `docs/fonts/`.
