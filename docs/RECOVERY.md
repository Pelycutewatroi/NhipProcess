# Rish và khôi phục

## Kết nối

Mặc định dùng Shizuku API. Với Rish, xuất hai tệp từ ứng dụng Shizuku chính thức. Trong Cài đặt chọn Nhập cặp Rish, đánh dấu cả rish và rish_shizuku.dex. Task Manager kiểm tra chứng thư APK đã cài, phiên bản 13.x từ mã 1086 và đối chiếu từng byte với assets trong APK. Phiên bản phân phối có chứng thư khác hoặc script đã sửa sẽ bị từ chối. Không dùng DEX ngẫu nhiên trên mạng. Chỉ bản sao trong noBackupFilesDir được chạy, đặt chỉ đọc trước khi ghi nội dung. Tệp rish chỉ để đối chiếu. Lệnh khởi chạy được xây dựng sẵn và đặt RISH_APPLICATION_ID=vn.nhip.

Kiểm tra id -u phải trả 2000. Nếu Android chặn app_process hoặc không có quyền, quay lại Binder. Rish cho phép xem ps, chẩn đoán, phục hồi và thực hiện thao tác khi có đủ thông tin an toàn. Rish đơn lẻ không có observer hoặc dữ liệu FGS có cấu trúc nên không theo dõi tự động và không phân loại được ứng dụng nền. Chọn Có PID trong Lọc để xem các ứng dụng đang có tiến trình.

## Khi không mở được Task Manager

1. Nếu còn hoạt động, dùng Tắt quy tắc trong thông báo. Nếu cần dừng Task Manager bằng ADB, kiểm tra user bằng `adb shell am get-current-user`, sau đó dùng `adb shell am force-stop --user 0 vn.nhip` cho user 0. Mở lại có thể khiến quy tắc cũ tiếp tục nếu chưa tắt. Không mở lại trước khi kiểm tra.
2. Mở tệp đã xuất. So UID, phiên bản, chữ ký, user, thời gian cài và trạng thái dự kiến với gói hiện tại. Nếu đã cài lại, thay đổi danh tính hay khác mode dự kiến, dừng ở bước đối chiếu. Không chạy toàn bộ tệp như script. Tên gói ví dụ sau thuộc ứng dụng thử.
3. Với [ADB](https://developer.android.com/tools/adb), đọc trước.

```sh
adb shell dumpsys package vn.probe
adb shell cmd appops get --user 0 vn.probe RUN_IN_BACKGROUND
adb shell cmd appops get --user 0 vn.probe RUN_ANY_IN_BACKGROUND
```

4. Chạy riêng đúng lệnh được xuất cho từng trường. Chỉ khi giá trị ban đầu là DEFAULT và sau thay đổi là DISABLED_USER mới dùng ví dụ sau.

```sh
adb shell pm default-state --user 0 vn.probe
```

Nếu giá trị trước là ENABLED thì dùng enable. Nếu trước là DISABLED_USER, giữ disable-user. Với AppOps chỉ đặt về mode đã lưu của từng op. Không reset hàng loạt và không mặc định allow. Đọc lại để xác minh. Nếu Task Manager bị gỡ mà chưa xuất bản sao, không có cách đáng tin cậy để suy ra mọi mode cũ.

## Termux

Dùng bản xuất chính thức riêng cho Termux. Sao chép vào thư mục HOME riêng, cấp quyền Shizuku cho Termux nếu bạn muốn dùng backend này. Thay đường dẫn nguồn bằng thư mục đã chọn lúc xuất.

```sh
cp ~/storage/downloads/rish ~/rish
cp ~/storage/downloads/rish_shizuku.dex ~/rish_shizuku.dex
chmod 400 ~/rish_shizuku.dex
export RISH_APPLICATION_ID=com.termux
sh ~/rish -c id
sh ~/rish -c 'cmd appops get --user 0 vn.probe RUN_IN_BACKGROUND'
```

Chỉ dùng dòng Rish đã xuất nếu id xác nhận uid=2000. Thực hiện các bước kiểm tra như với ADB. Khôi phục trạng thái gói không thể phục hồi công việc chưa lưu, PendingIntent, phiên kết nối hay các tác vụ đã bị hủy.
