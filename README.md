# chromix

**Mô-đun LSPosed mang trải nghiệm mở rộng cấp desktop cho Android Chrome chính thức.**

Không cần chuyển sang trình duyệt sửa đổi; tích hợp trực tiếp vào Google Chrome gốc (`com.android.chrome`) các tính năng **userscript, chặn quảng cáo uBlock Origin, chuyển download sang downloader ngoài, tăng cường quyền riêng tư mạng native** cũng như **điều khiển AI cục bộ tùy chọn (MCP)**.

---

## Tính năng chính

### 1. Userscript
- **Cài đặt và quản lý một chạm**: Khi duyệt Greasy Fork và các trang script khác, chặn trước liên kết `.user.js` để xem và cài đặt; hỗ trợ nhập từ máy, trình soạn thảo tích hợp với syntax highlighting, bật/tắt theo từng site và luật loại trừ tùy chỉnh.
- **Khả năng tương thích cao**: Hiện thực các API `GM_*` / `GM.*` thường dùng theo ngữ nghĩa của Violentmonkey (lưu trữ dữ liệu, request cross-origin, download file, clipboard, notification, tab, menu, Cookie và nhiều API khác); hỗ trợ `document-start` / `document-body` / `document-end`, môi trường page / isolated, và iframe same-origin / cross-origin.

### 2. Chặn quảng cáo (dựa trên uBlock Origin core)
- **Sẵn sàng dùng ngay**: Có sẵn các subscription chặn quảng cáo mobile phổ biến; hỗ trợ subscription tùy chỉnh, rule tùy chỉnh và mở khóa per-site một chạm.
- **Khả năng filter đầy đủ**: Chặn network request, dọn tham số tracking trên URL (`removeparam`), ẩn phần tử quảng cáo, redirect resource tích hợp, inject Scriptlet, và **chọn phần tử trên trang để chặn trực tiếp**.
- **CocCoc-lite (tùy chọn)**: Bật một chạm các recommended filters, **ABPVN** tiếng Việt, tracking/malicious/privacy protection; **Acceptable Ads** là exception list riêng, mặc định tắt. Hỗ trợ bật/tắt per-page / per-site; custom subscriptions, custom rules, custom `@@`, site exceptions không bị xóa.

### 3. Tăng cường Chrome native
- **Chuyển download sang downloader ngoài**: Chặn download trên web và chuyển tiếp sang ADM, 1DM, Aria2 hoặc downloader bên thứ ba khác; có thể chuyển lại system download bất cứ lúc nào.
- **Tắt WebRTC / Tắt QUIC**: Áp dụng trực tiếp qua cấu hình Chromium native (chặn rò rỉ IP thật qua WebRTC UDP không đi qua proxy, áp dụng cho tab thường và incognito; tắt HTTP/3 QUIC để fallback TCP), không phụ thuộc inject script.
- **Giao diện native**: Tất cả lối vào được nhúng vào Chrome Settings, **site controls** bên trái address bar và menu `⋮` góc phải; hỗ trợ light/dark và Material Design 3.

### 4. Backup và restore theo từng phần
- Xuất backup ZIP có manifest cho **Userscripts**, **Ad blocking** và **Chrome settings**; khi restore có thể xem trước nội dung, chọn từng phần, chọn **thay thế hoàn toàn** hoặc **merge import**.

### 5. Điều khiển AI cục bộ (MCP, mặc định tắt)
- Có thể bật local MCP service để desktop hoặc AI client trên máy điều khiển các tab Chrome thường; hỗ trợ Streamable HTTP / SSE hoặc bridge qua `adb forward` + [tools/mcp_stdio.py](tools/mcp_stdio.py).

---

## Môi trường

| Mục | Yêu cầu |
| :--- | :--- |
| Trình duyệt mục tiêu | Google Chrome (`com.android.chrome`) |
| Kiến trúc thiết bị | `arm64-v8a` |
| Phiên bản hệ thống | Android 9.0 trở lên (`minSdk 28`) |
| Framework Xposed | LSPosed (API 102) |
| Phiên bản kiểm tra gần nhất | Chrome `158.0.8127.107` |

> chromix tự động phân tích các lối vào nội bộ của Chrome qua cấu trúc DEX offline ngay khi khởi động lần đầu, không phụ thuộc tên obfuscation hardcoded; sau khi Chrome cập nhật thông thường, phần lớn trường hợp vẫn tự thích nghi.

---

## Bắt đầu nhanh

1. Tải APK từ **Releases** (bản chính thức hoặc Pre-release phát triển; gói `debug` kèm thêm lối vào tự kiểm tra tích hợp).
2. Mở **LSPosed Manager** → bật `chromix` → scope chỉ chọn **Chrome (`com.android.chrome`)**.
3. **Force stop** và mở lại Chrome.
4. Trong Chrome:
   - **Toàn bộ cài đặt và quản lý**: Góc phải `⋮` → **Settings** → **chromix**
   - **Điều khiển nhanh cho trang hiện tại**: Bấm biểu tượng **site controls** bên trái address bar (hoặc menu `⋮`) → **Userscripts** / **Ad blocking**

---

## Gợi ý sử dụng

- **Trước khi tắt hoặc gỡ mô-đun**: Nếu đã bật **Disable WebRTC** hoặc **Disable QUIC**, vì chúng ghi trực tiếp vào cấu hình Chrome native, hãy vào **Settings → chromix → Chrome settings**, tắt các switch tương ứng để khôi phục mặc định trước khi tắt/gỡ mô-đun.
- **Incognito**: Userscripts và ad blocking mặc định chỉ hoạt động trên tab thường; **Disable WebRTC** / **Disable QUIC** áp dụng cho cả tab thường và incognito.
- **Xử lý sự cố**: Nếu sau khi Chrome cập nhật các lối vào bất thường, vào **Settings → chromix → Debug**, kiểm tra **Hook Status** và **Module Log**.

---

## Build từ source

```bash
# 1. Build và kiểm tra Android module (native bridge arm64, JVM unit tests, Lint)
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug

# 2. Bundle lại và test uBlock Origin ad blocking engine
cd adblock && node tools/bundle_android.mjs && npm run verify-vendor && npm test
```

---

## Open source license

Project được phát hành theo [GNU General Public License v3.0 or later](LICENSE.txt). Thông tin về thành phần bên thứ ba và license xem [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) và [adblock/THIRD_PARTY_NOTICES.md](adblock/THIRD_PARTY_NOTICES.md).
