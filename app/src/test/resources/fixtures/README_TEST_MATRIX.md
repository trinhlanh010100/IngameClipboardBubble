# ICB – Bộ kiểm thử dữ liệu và tình huống

**Mục đích:** bộ fixture dùng lặp lại cho CI và kiểm tra thủ công. Đây là tập tình huống bao phủ rộng, không thể chứng minh mọi lỗi có thể tồn tại.

## Fixture files
- `valid_comprehensive.json`: JSON schema v6; nội dung tiếng Việt, Unicode mở rộng, emoji, URL, số điện thoại, khoảng trắng, CR/LF/tab, ký tự escape, metadata, thư mục cha/con, recent, trash và dữ liệu trùng.
- `structured_v3.txt`: TXT có cấu trúc; folder path, nickname, pin, nội dung gốc, escape cho newline/tab/backslash.
- `plain_utf8.txt`: TXT danh sách thuần UTF-8, gồm tiếng Việt, emoji, URL, số và khoảng trắng.
- `invalid_malformed.json`: JSON có kiểu dữ liệu sai và value rỗng; phải từ chối, không được biến thành backup rỗng.
- `invalid_unknown_version.txt`: phiên bản TXT không hỗ trợ; phải báo lỗi rõ ràng.
- Dữ liệu tải lớn được tạo trong test, không commit tệp hàng chục MB: 10, 100, 500, 1.000, 5.000, 10.000 và biên 50.000/50.001.

## Test matrix

| Nhóm | Ca kiểm thử | Kết quả mong đợi |
|---|---|---|
| Clipboard | Văn bản thường, tiếng Việt, Unicode mở rộng, emoji | Lưu nguyên văn, không chuẩn hóa |
| Clipboard | Đầu/cuối có space, tab, CR/LF, chuỗi nhiều dòng | Giữ đúng từng ký tự |
| Clipboard | URL, email, số điện thoại, địa chỉ, mã ngắn/dài | Lưu như text, không tự phân loại/sửa |
| Clipboard | Chuỗi rỗng / clipboard không truy cập được | Báo thất bại, không báo lưu thành công |
| Duplicate | Trùng exact cùng thư mục | Không tạo bản ghi mới; báo duplicate |
| Duplicate | Trùng exact khác thư mục | Không tự chuyển thư mục gốc |
| Duplicate | Khác một space / chữ hoa-thường / Unicode codepoint | Không tự trim hoặc tự đổi nội dung |
| Sync | App → Quick; Quick → App | Cùng record ID, value, folder; hiện ở All và Recent |
| Sync | Màn hình bị stop/resume trong lúc capture | Khi quay lại, bỏ filter cũ nếu bỏ lỡ revision |
| Folders | Tạo, đổi tên, xóa, khôi phục, folder cha/con | Không mất nội dung; không tạo quan hệ vòng |
| Selection | Chọn folder, bỏ chọn một item, chọn nhiều folder | Phạm vi nhập đúng lựa chọn |
| Import | JSON v6, JSON legacy array, names_json dạng string | Nhập đúng schema tương thích |
| Import | JSON rỗng, sai cú pháp, sai kiểu, null, thiếu value | Từ chối an toàn; không ghi đè dữ liệu |
| Import | Group ID thiếu, parent thiếu, parent cycle | Không crash; dữ liệu được xử lý theo quy tắc migration |
| TXT | UTF-8, BOM, UTF-16 LE/BE, CRLF/LF, plain và structured | Đọc đúng encoding và nội dung |
| TXT | Version tương lai, >50.000 dòng | Từ chối có thông báo |
| Excel | XLSX round-trip, sharedStrings, ký tự XML đặc biệt | Giữ nguyên nội dung và metadata được hỗ trợ |
| Excel | ZIP sai, thiếu worksheet, file nén bất thường | Từ chối an toàn, giới hạn giải nén |
| Data size | 10/100/500/1k/5k/10k/50k/50k+ | Không mất dòng; giới hạn được báo đúng |
| History | Undo, Redo, xóa rồi khôi phục, mở lại app | Trạng thái nhất quán |
| Search/filter | All, Recent, folder, favorite, pinned, tìm kiếm | Không che khuất record đã lưu |
| UI/Overlay | Tap, double tap, long press, drag, resize, Back | Đúng hành động, không cướp focus |
| Android 15 | Clipboard permission notice, overlay, keyboard, Activity lifecycle | Không nháy màn hình/keyboard bất thường |
| Stability | Xoay màn hình, process recreation, thiếu bộ nhớ | Không crash/mất dữ liệu đã commit |

## Phân loại kết quả
- **CI unit test:** logic thuần, parser, duplicate, data migration và giới hạn.
- **Emulator instrumentation:** SharedPreferences, lifecycle và Android APIs có thể giả lập.
- **Thiết bị thật:** overlay, clipboard restriction, focus/keyboard, hiệu năng và hành vi riêng của Realme UI.
- Không đánh dấu PASS nếu ca chưa chạy; ghi rõ NOT RUN hoặc BLOCKED.
