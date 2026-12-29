# Kiểm thử và giới hạn

## Chạy lại

Dùng workflow Android trên GitHub Actions, xem artifact reports, apk, api35-device và api35-release của **cùng commit**. DeviceTest và LoadTest kiểm tra ro.kernel.qemu trước khi dùng shell. scripts/device.sh chỉ dành cho emulator dùng một lần, không chạy script này trên máy thật. CI tạo 30 gói từ mã nguồn Probe cộng một gói có khai báo sharedUserId. Không sử dụng ứng dụng cá nhân làm mục tiêu.

Các unit test trong CoreTest kiểm tra danh sách lệnh và package có ký tự gây injection, cờ phân loại, giới hạn trong user hiện tại, quyền chọn gói nhạy cảm, shared UID, isolated UID, nhiều tiến trình, tìm kiếm, bộ lọc, AppOps, xung đột journal, trường thay đổi một phần, cooldown, tạm mở khóa, trạng thái kết nối và PID reuse. Đây là kiểm tra logic trong JVM. Test serialize journal không tương đương sự cố mất điện thật.

DeviceTest sử dụng API của Task Manager bên trong bản debug, không thêm endpoint kiểm thử vào release. Probe khởi động thêm tiến trình :remote khi mở, có nút tạo dịch vụ cô lập, foreground service 60 giây và job trễ. LoadTest điều khiển bằng instrumentation và đo từ ADB. Kiểm tra release dùng cùng APK chưa ký với bản bàn giao, ký tạm trên runner để xác minh khởi động và kết nối. Khóa ký phát hành chỉ tồn tại bên ngoài runner.

## Quy trình kiểm tra riêng trên máy ColorOS

Chỉ thử khi chủ thiết bị đồng ý cài, cho phép quyền và mở ứng dụng thử. Không dùng script emulator. Lệnh dưới đây dùng ADB trên máy tính đã được chủ thiết bị phê duyệt. Các lệnh thay đổi chỉ dùng cho chính hai ứng dụng Task Manager. Kiểm tra trước rằng package và chứng thư khớp, không có bản cài trùng. Không dùng uninstall để xử lý lỗi chữ ký nếu còn dữ liệu hoặc quy tắc.

```sh
adb shell am get-current-user
adb shell pm path vn.nhip
adb shell pm path vn.probe
adb install Task-Manager-1.0.2.apk
adb install probe-debug.apk
adb shell am start -W -n vn.probe/.Probe
adb shell ps -A -o PID,UID,RSS,NAME | grep vn.probe
adb shell dumpsys package vn.probe
adb shell cmd appops get --user 0 vn.probe RUN_IN_BACKGROUND
adb shell cmd appops get --user 0 vn.probe RUN_ANY_IN_BACKGROUND
```

Đổi user 0 nếu kết quả đầu tiên khác. Mở Task Manager và tự cấp quyền Shizuku. Ghi enabled, UID, phiên bản và hai mode ban đầu. Tìm theo tên gói, PID và UID, thử bộ lọc, chọn nhiều, nhấn giữ sao chép. Bật lọc gói hệ thống, kiểm tra cảnh báo rồi hủy. Chỉ xác nhận thao tác với Probe.

| Kịch bản trên Probe | Kết quả cần kiểm tra |
|---|---|
| Kéo xuống ở đầu danh sách | Vòng quay hiện khi đọc dữ liệu rồi biến mất. Giữ nguyên bộ lọc và từ khóa |
| Dừng một lần | FLAG_STOPPED, hết PID. Probe biến mất ngay ở bộ lọc mặc định. Mở lại được |
| Hạn chế nền rồi khôi phục | Hai op về đúng mode ban đầu |
| Disable rồi khôi phục | Kiểm tra enabled ban đầu, kể cả 0 nghĩa là DEFAULT |
| Mở foreground service | Nhìn thấy cảnh báo và vẫn có thể dừng Probe |
| Tự dừng sau khi rời | Mở sử dụng được. Rời app, đợi grace cộng chu kỳ quét |
| Strict, mở lại nhiều lần | Kiểm tra nhật ký, cooldown, backoff và cảnh báo |
| Khôi phục sát lúc có callback | Không còn lệnh mới khi restore hoàn tất |
| Tạm ngừng, đóng UI | Không monitor khi đã tạm ngừng, không có auto hoặc chỉ disable |
| Bị ngắt quyền hoặc ngắt server | Dừng tác vụ đang chờ, giữ journal và kiểm tra trạng thái sau kết nối lại |
| Cập nhật, gỡ, cài lại Probe | Không áp dụng dữ liệu cũ nếu định danh đổi |

Dùng nhật ký và lặp lại lệnh đọc ps, dumpsys, appops để đối chiếu. Thử crash, thu hồi quyền, reboot, xung đột AppOps hay lỗi từng phần chỉ trên thiết bị thử cô lập hoặc khi đã được cấp quyền riêng. Khi hoàn tất, tắt quy tắc và khôi phục trước khi gỡ ứng dụng thử.

## Kết quả bản 1.0.0

Bản phát hành được tạo từ [commit c19ba6c](https://github.com/Pelycutewatroi/NhipProcess/commit/c19ba6cfee8c35da62217afe57b820ca21e304db), [run 50467136011](https://github.com/Pelycutewatroi/NhipProcess/actions/runs/50467136011). Thay đổi tài liệu sau commit này không thay đổi APK.

| Kiểm tra | Kết quả |
|---|---|
| JUnit | 11/11 qua, 0 bỏ qua |
| Lint debug | 0 lỗi, 49 cảnh báo. 26 SetTextI18n, 8 PrivateApi, 8 UseKtx, 5 GradleDependency, 1 OldTargetApi, 1 ApplySharedPref |
| Release | R8, target 35, min 30, không có quyền Internet. Chữ ký v3, CRC, zipalign và SHA-256 sau chép đã kiểm tra |
| Khởi chạy release API 35 x86_64 | Qua. UI XML ghi Shizuku 13, UID 2000 và 42 ứng dụng đang chạy. ps thấy bridge |
| Thu hồi quyền | Qua. Sau khi thu hồi quyền API_V23 và mở lại trên emulator, UI hiện Cấp quyền, bỏ PID và số liệu đang chạy |

Lần cài thử đầu tiên thay debug bằng release có chứng thư khác trong cùng phiên Shizuku. Dù pm grant đã chạy, giao diện dừng ở Cấp quyền. Hai bản được thử lại trên hai emulator độc lập, cấp quyền trước khi khởi động server. Chưa kết luận nguyên nhân nội bộ của lần thay bản cài đó.

Cảnh báo API nội bộ tập trung ở đường Binder có kiểm tra runtime và fallback. Một số nhãn kỹ thuật như UID, RSS, Cached, Strict, mã lỗi và tên thao tác trong lịch sử chưa được bản địa hóa hoàn toàn. Dùng ID người dùng và giá trị mode gốc khi khôi phục.

### Chưa xác minh

Chưa cài Nhịp lên máy ColorOS. Chưa xác minh bản Rish chạy từ ngữ cảnh ứng dụng trên ROM này, biến thể user clone, deep sleep kéo dài, tác động game, thu hồi quyền ngay giữa Binder RPC, khởi động lại máy thật, crash tại từng điểm ghi journal, mất Shizuku giữa lệnh, thay đổi danh tính gói ngoài thực tế và mọi tình huống lỗi một phần trên ROM OEM. Kiểm tra host-side mô phỏng một phần các trường hợp này. Chưa có chứng nhận không rò rỉ bộ nhớ dài hạn. Không có cam kết chặn tuyệt đối mọi lần khởi động.

### Kết quả chức năng emulator

DeviceTest và LoadTest đều trả OK (1 test mỗi lớp). Đã kiểm tra Probe nhiều tiến trình, gói được bảo vệ, force-stop một lần, hai AppOps, disable và khôi phục chính xác, strict, tạm mở khóa, cho mở ở tiền cảnh rồi dừng sau khi rời, khôi phục và mở lại không bị dừng tiếp. Có gói thử khai báo sharedUserId và kiểm thử ánh xạ UID chung trên JVM. Không suy ra đã kiểm tra mọi biến thể shared UID trên máy thật. Benchmark H quan sát 4/5 lần dừng trong cửa sổ kiểm tra. Các ngưỡng CPU, PSS và jank là kết quả đo riêng, không phải điều kiện thành công của job CI.
