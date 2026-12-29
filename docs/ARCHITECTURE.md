# Kiến trúc và cơ sở lựa chọn

## Luồng dữ liệu

Main và Rows dùng Material Views, bottom sheet, RecyclerView, DiffUtil và payload cho phần thay đổi. Tải icon ngoài main thread với hai tác vụ song song, giới hạn 48 mục. Khi giao diện dừng, bỏ danh sách và cache icon. Screen là StateFlow, thu thập theo lifecycle. Nhip gộp tín hiệu bằng Channel.CONFLATED và tuần tự hóa đọc, ghi, rollback và tác vụ monitor bằng Mutex.

Packages đọc PackageManager cho user hiện tại, có QUERY_ALL_PACKAGES để quản lý danh sách, lấy cờ hệ thống 1 và cập nhật hệ thống 128. Không suy nguồn gốc từ đường dẫn APK. Processes dùng UID, danh sách pkgList của AMS và user. Không suy từ tiền tố tên tiến trình. Các tiến trình cô lập cần bằng chứng từ AMS. Gói dùng chung UID có cảnh báo khi thao tác. ps bổ sung hàng native khi mở UI, cache tối đa 15 giây. Kéo xuống, thay đổi trạng thái hoặc thiếu RSS đều yêu cầu ps mới. RSS ưu tiên stat, sau đó là VmRSS trong status có kiểm tra UID, cuối cùng là dòng ps khớp PID, UID và tên. Dữ liệu từ ps riêng lẻ không đủ để tự dừng an toàn.

Backend gồm Remote và Rish. Remote dùng API và provider của [Shizuku](https://github.com/RikkaApps/Shizuku) với [UserService chính thức](https://github.com/RikkaApps/Shizuku-API). Worker được tạo bằng Context của ứng dụng, so khớp UID caller và UID shell trước tác vụ, xóa calling identity tạm thời rồi khôi phục trong finally. AIDL định nghĩa các thao tác có giới hạn. Mã destroy do giao thức UserService quy định. Không có endpoint nhận chuỗi shell. Quyền quản lý không được đưa vào activity intent. Service giám sát không export.

## Binder, AppOps và observer

Đối chiếu với [AOSP Android 15](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android15-release/).

- IActivityManager cung cấp getRunningAppProcesses, getServices và forceStopPackage. IPackageManager có setApplicationEnabledSetting với callingPackage. Lấy đúng chữ ký tại runtime trong tiến trình UID 2000. Nếu thiếu phương thức thay đổi, dùng am hoặc pm. Sau lỗi gọi phương thức đã tồn tại, không phát lại mù quáng cùng thao tác. Xác minh bằng PackageManager và snapshot.
- IActivityTaskManager.getTasks trả về tác vụ, không ánh xạ hết tiến trình và có thể bị lọc theo quyền. Dùng importance của AMS, giữ ứng dụng TOP hoặc đang hiển thị trong chế độ cho phép mở. Nếu không lấy được danh sách FGS, không áp dụng auto-kill.
- IAppOpsService.setMode dùng mã op số, UID, package và mode. Task Manager dùng cmd appops với tên công khai cho hai thao tác ít xảy ra, kiểm tra mode và đọc lại. Không dùng setUidMode. [Hạn chế nền AOSP](https://source.android.com/docs/core/power/app_mgmt) có thể còn bị OEM điều chỉnh.
- [ActivityManagerService](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android15-release/services/core/java/com/android/server/am/ActivityManagerService.java) kiểm tra PACKAGE_USAGE_STATS cho IUidObserver và SET_ACTIVITY_WATCHER cho IProcessObserver. Ưu tiên đăng ký theo UID. Mã callback lấy từ Stub runtime, kiểm tra descriptor, UID hệ thống, chỉ đọc UID đầu tiên của các callback đã biết. Không dùng mã transaction hệ thống cố định. IProcessObserver không phải nguồn tin đầy đủ cho khởi động nền, không đăng ký thêm observer thứ hai.
- Tín hiệu UID được gộp trong 200 ms. Tái kiểm tra kể cả khi đăng ký thành công vì ROM có thể không phát callback. UI 3–5 giây, nền 5–15 giây, màn hình tắt 30–90 giây. Chu kỳ có thể dài hơn khi máy ngủ. Không wakelock hay báo thức đánh thức thiết bị. Theo dõi dùng [FGS specialUse](https://developer.android.com/develop/background-work/services/fgs/service-types) với mô tả chức năng và nút tạm dừng, tắt quy tắc. Không tự khởi chạy lại sau reboot. UserService không chạy daemon và bị unbind khi không cần.
- Rish là lựa chọn thủ công. Không chạy song song với Binder cho một thao tác. Chỉ chạy tập lệnh cố định qua app_process, timeout 6 giây, giới hạn 192 KiB cho mỗi luồng, phân biệt stdout, stderr và exit code. Hạn chờ RPC 9 giây. Một lệnh đã đến hệ thống có thể vẫn hoàn tất sau timeout. Journal và đọc lại bảo vệ cho tình huống đó.

## Lưu trữ và phục hồi

Recovery ghi journal bằng commit đồng bộ trên IO trước lệnh thay đổi. Định danh gồm user, UID, thời điểm cài và cập nhật, version code, SHA-256 chứng thư. Lưu trạng thái trước, giá trị dự kiến, kết quả đã kiểm tra, chế độ quy tắc và thời điểm. Nhật ký tối đa 150 bản ghi, dọn mục quá 30 ngày khi có lần ghi mới. Bản ghi đang khóa không bị loại theo hạn lịch sử.

Khôi phục đánh dấu hủy, tắt auto trước, kiểm tra định danh, so sánh actual với before và after theo trường. Nếu đã trở lại before thì không ghi lại. Trường có xung đột được giữ để xem xét. Nếu thiết lập nhiều trường thất bại, thử hoàn tác những trường mới theo thứ tự ngược. Khi khởi động lại, đối chiếu PENDING và tránh phát lại lệnh cũ. Không thể đảo ngược việc [Android 15 hủy PendingIntent](https://developer.android.com/about/versions/15/behavior-changes-all#stopped-state). Không có giao dịch nguyên tử giữa ứng dụng và system_server.

## Nguồn tham khảo thiết kế

[Hail](https://github.com/aistra0528/Hail) và [App Manager](https://github.com/MuntashirAkon/AppManager) là dự án GPL có các cách đóng băng và quản lý AppOps. [Ice Box](https://icebox.catchingnow.com/guide/other-modes/) mô tả các cách dùng quyền từ dịch vụ khác, gồm Brevent. Chỉ tham khảo hành vi công khai của Ice Box và Brevent. Không nhúng mã của các ứng dụng này. Chọn disable-user theo từng user để giữ dữ liệu, tách biệt với quy tắc phản ứng theo thời gian.

## Đường Binder khi đóng giao diện

Khi `Monitor` hiện diện trên API 35, Direct yêu cầu Worker phản chiếu chữ ký và số giao dịch từ các Stub ngay trên máy. Các giá trị không được lưu qua phiên, không do intent cung cấp. Direct chỉ có các hàm đọc tiến trình và dịch vụ, đăng ký hoặc hủy observer và force-stop sau kiểm tra an toàn. Dùng ShizukuBinderWrapper với descriptor đã đối chiếu để chạy trong quyền của server. Kiểm tra giao diện đọc trước. Nếu thiếu phương thức, phiên bản khác, danh sách không có chính Task Manager hoặc không quan sát được FGS của Task Manager, tiếp tục dùng Worker. Khi đủ khả năng, giải phóng tiến trình Worker sau khi chuyển sang Direct. Nếu lần đọc Direct hỏng, bỏ mẫu, dừng Direct và nối lại Worker ở lần sau. Không phát lại thao tác ghi thất bại trên backend khác.

Khi UI hiện trở lại cần Worker để lấy RSS, CPU và đọc AppOps. API Android ngoài SDK có thể thay đổi theo bản vá. Kết quả kiểm thử API 35 của AOSP không bảo đảm mọi bản ColorOS có cùng quyền hay dữ liệu. Cảnh báo PrivateApi của lint được giữ lại để dễ rà soát theo ROM.
