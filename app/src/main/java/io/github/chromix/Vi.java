package io.github.chromix;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Vietnamese text for the personal i18n-vi build. Keys are original Chinese UI strings. */
public final class Vi {
    private static final Map<String, String> TRANSLATIONS = new HashMap<>();

    static {
        TRANSLATIONS.put("\n\n用于跨站点子框架（OOPIF）同步继承预加载脚本；未激活或不支持当前 Chrome 构建时自动降级为纯 CDP 模式，不影响主页面常规功能。", "Được sử dụng để đồng bộ hóa và kế thừa các tập lệnh tải trước cho các khung con liên trang (OOPIF); tự động hạ cấp xuống chế độ CDP thuần túy khi bản dựng Chrome hiện tại không được kích hoạt hoặc không được hỗ trợ, điều này không ảnh hưởng đến các chức năng thông thường của trang chính.");
        TRANSLATIONS.put("\n下载服务　Android DownloadManager\n任务编号　", "Dịch vụ tải xuống　Android DownloadManager\nMã số tác vụ");
        TRANSLATIONS.put("\n仅接管普通页，已自动排除无痕标签页", "Chỉ tiếp quản các tab thông thường, các tab ẩn danh đã được tự động loại trừ");
        TRANSLATIONS.put("\n传递内容　原始链接（保留编码及查询参数）；不附加 Cookie 或请求头", "Chuyển nội dung　Liên kết gốc (giữ lại mã hóa và các tham số truy vấn); Không thêm Cookie hoặc tiêu đề yêu cầu");
        TRANSLATIONS.put("\n保存文件　Download/", "Lưu tệp　Tải xuống/");
        TRANSLATIONS.put("\n原因　来源标签页不在前台或窗口没有焦点", "Nguyên nhân　Tab nguồn không ở chế độ nền trước hoặc cửa sổ không có tiêu điểm");
        TRANSLATIONS.put("\n命中规则：", "Quy tắc trúng:");
        TRANSLATIONS.put("\n回退原因　所选应用已不可用", "Lý do hoàn tác　Ứng dụng đã chọn không còn khả dụng");
        TRANSLATIONS.put("\n回退原因　所选应用已卸载或停用", "Lý do hoàn tác　Ứng dụng đã chọn đã bị gỡ cài đặt hoặc vô hiệu hóa");
        TRANSLATIONS.put("\n回退原因　所选应用没有可用的链接接收入口", "Lý do hoàn tác　Ứng dụng đã chọn không có cổng kết nối khả dụng");
        TRANSLATIONS.put("\n已运行的页面需刷新后停止。", "Trang đang chạy cần được làm mới để dừng lại.");
        TRANSLATIONS.put("\n接收入口　", "Cổng nhận");
        TRANSLATIONS.put("\n文件头　已解析 Content-Disposition", "Tiêu đề tệp　đã phân tích cú pháp Content-Disposition");
        TRANSLATIONS.put("\n结果　Android 已接受启动；下载是否成功由目标应用处理", "Kết quả Android đã chấp nhận khởi chạy; ứng dụng đích sẽ xử lý việc tải xuống có thành công hay không");
        TRANSLATIONS.put("\n请求地址　", "Địa chỉ yêu cầu");
        TRANSLATIONS.put("\n请求方法　", "Phương thức yêu cầu");
        TRANSLATIONS.put(" · 上次更新 ", "· Cập nhật lần gần nhất");
        TRANSLATIONS.put(" · 保存时保留完整脚本", "· Giữ lại toàn bộ script khi lưu");
        TRANSLATIONS.put(" · 刷新后停止", "· Dừng sau khi tải lại");
        TRANSLATIONS.put(" · 匹配 ", "Khớp");
        TRANSLATIONS.put(" · 固定令牌", "· Token cố định");
        TRANSLATIONS.put(" · 已加载 ", "· Đã tải");
        TRANSLATIONS.put(" · 已结束 ", "· Đã kết thúc");
        TRANSLATIONS.put(" · 异常 ", "dị thường");
        TRANSLATIONS.put(" · 待验证 ", "· Chờ xác minh");
        TRANSLATIONS.put(" · 总开关已关闭", "· Công tắc tổng đã tắt");
        TRANSLATIONS.put(" · 旧版整站排除", "· Loại trừ toàn bộ trang web phiên bản cũ");
        TRANSLATIONS.put(" · 显示最近 ", "· Hiển thị gần đây nhất");
        TRANSLATIONS.put(" · 普通标签页 ", "· Tab thông thường");
        TRANSLATIONS.put(" · 本页已拦截 ", "· Trang này đã bị chặn");
        TRANSLATIONS.put(" · 累计调用 ", "· Tổng số lần gọi");
        TRANSLATIONS.put(" · 耗时 ", "tốn thời gian");
        TRANSLATIONS.put(" · 脚本设置与权限", "· Cài đặt và quyền hạn của script");
        TRANSLATIONS.put(" · 随当前文档继续运行", "· Tiếp tục chạy với tài liệu hiện tại");
        TRANSLATIONS.put(" 个例外站点", "Trang web ngoại lệ");
        TRANSLATIONS.put(" 个元素", "thành phần");
        TRANSLATIONS.put(" 个可用更新", "bản cập nhật khả dụng");
        TRANSLATIONS.put(" 个命令", "Lệnh");
        TRANSLATIONS.put(" 个失败", "Lần thất bại");
        TRANSLATIONS.put(" 个标签页", "tab");
        TRANSLATIONS.put(" 个框架", "Khung");
        TRANSLATIONS.put(" 个用户脚本", "Script người dùng");
        TRANSLATIONS.put(" 个站点", "Điểm");
        TRANSLATIONS.put(" 个自定义订阅", "Đăng ký tùy chỉnh");
        TRANSLATIONS.put(" 个订阅更新失败", "Cập nhật  đăng ký không thành công");
        TRANSLATIONS.put(" 之间的行号", " giữa số dòng");
        TRANSLATIONS.put(" 字符", " ký tự");
        TRANSLATIONS.put(" 条", "đường");
        TRANSLATIONS.put(" 条规则", "Quy tắc");
        TRANSLATIONS.put(" 条记录", "ghi chú");
        TRANSLATIONS.put(" 次", "lần");
        TRANSLATIONS.put(" 行", " dòng");
        TRANSLATIONS.put(" 行 · ", " dòng · ");
        TRANSLATIONS.put(" 项", "Hạng mục");
        TRANSLATIONS.put(" 项 · 资源 ", "Mục · Tài nguyên");
        TRANSLATIONS.put(" 项失败：", "Mục thất bại:");
        TRANSLATIONS.put(" 项异常", "Mục bất thường");
        TRANSLATIONS.put(" 项待验证", "Mục cần xác minh");
        TRANSLATIONS.put("%,d 条已编译规则", "%,d quy tắc đã biên dịch");
        TRANSLATIONS.put("%,d 条规则 · 上次更新 %s", "%,d quy tắc · Cập nhật lần cuối %s");
        TRANSLATIONS.put("*://example.com/* 或 /regex/", "*://example.com/* hoặc /regex/");
        TRANSLATIONS.put("0 项", "Hạng mục");
        TRANSLATIONS.put("ADB 转发", "Chuyển tiếp ADB");
        TRANSLATIONS.put("ADB 连接命令（含令牌）已复制", "Lệnh kết nối ADB (bao gồm mã thông báo) đã được sao chép");
        TRANSLATIONS.put("CSS 选择器", "Bộ chọn CSS");
        TRANSLATIONS.put("CSS 选择器无效，请修改或重新选择元素", "Bộ chọn CSS không hợp lệ, vui lòng sửa đổi hoặc chọn lại phần tử");
        TRANSLATIONS.put("Chrome 已加载 · 引擎与桥接就绪", "Chrome đã được tải · Công cụ và cầu nối đã sẵn sàng");
        TRANSLATIONS.put("Chrome 未提供", "Chrome không cung cấp");
        TRANSLATIONS.put("Chrome 正在运行旧版模块，请重启 Chrome", "Chrome đang chạy mô-đun phiên bản cũ, vui lòng khởi động lại Chrome");
        TRANSLATIONS.put("Chrome 正在重载模块", "Chrome đang tải lại mô-đun");
        TRANSLATIONS.put("Chrome 设置", "Cài đặt Chrome");
        TRANSLATIONS.put("Chrome 重载失败，请重启 Chrome", "Tải lại Chrome không thành công, vui lòng khởi động lại Chrome");
        TRANSLATIONS.put("HTTP 地址", "Địa chỉ HTTP");
        TRANSLATIONS.put("HTTP 地址（含令牌）已复制", "Đã sao chép địa chỉ HTTP (bao gồm mã thông báo)");
        TRANSLATIONS.put("Hook 报告已复制", "Đã sao chép báo cáo Hook");
        TRANSLATIONS.put("Hook 状态", "Trạng thái Hook");
        TRANSLATIONS.put("HttpOnly 权限总开关已关闭；请到模块设置 → 脚本设置中允许。", "Công tắc chính cho quyền HttpOnly đã tắt; vui lòng vào Cài đặt mô-đun → Cài đặt script để cho phép.");
        TRANSLATIONS.put("JS 已开放", "JS đã mở");
        TRANSLATIONS.put("MCP ADB 连接命令", "Lệnh kết nối MCP ADB");
        TRANSLATIONS.put("MCP 令牌已重置", "Mã thông báo MCP đã được đặt lại");
        TRANSLATIONS.put("MCP 启动失败：", "Khởi động MCP không thành công:");
        TRANSLATIONS.put("MCP 调用详情", "Chi tiết gọi MCP");
        TRANSLATIONS.put("MCP 配置 JSON（含令牌）已复制", "Đã sao chép JSON cấu hình MCP (bao gồm mã thông báo)");
        TRANSLATIONS.put("Xposed 服务暂不可用", "Dịch vụ Xposed hiện không khả dụng");
        TRANSLATIONS.put("chromix Hook 状态\n", "Trạng thái chromix Hook");
        TRANSLATIONS.put("chromix MCP HTTP 地址", "Địa chỉ HTTP chromix MCP");
        TRANSLATIONS.put("chromix 以 GNU GPL v3.0 or later 开源。以下列出本应用所使用或参考的第三方开源库，点击条目可展开查看许可证全文。", "chromix được phát hành dưới dạng mã nguồn mở theo giấy phép GNU GPL v3.0 hoặc mới hơn. Dưới đây là danh sách các thư viện mã nguồn mở của bên thứ ba được sử dụng hoặc tham chiếu trong ứng dụng này. Nhấp vào mục để mở rộng và xem toàn văn giấy phép.");
        TRANSLATIONS.put("」，刷新网页后生效", "\", sẽ có hiệu lực sau khi tải lại trang web");
        TRANSLATIONS.put("一键更新", "Cập nhật bằng một chạm");
        TRANSLATIONS.put("一键更新全部 ", "Cập nhật tất cả bằng một chạm");
        TRANSLATIONS.put("上一个", "Trước");
        TRANSLATIONS.put("上一段", "Đoạn trước");
        TRANSLATIONS.put("上报请求", "Yêu cầu báo cáo");
        TRANSLATIONS.put("上次更新 ", "Cập nhật lần cuối");
        TRANSLATIONS.put("下一个", "Tiếp");
        TRANSLATIONS.put("下一段", "Đoạn tiếp theo");
        TRANSLATIONS.put("下拉或点击检查更新", "Kéo xuống hoặc bấm để kiểm tra cập nhật");
        TRANSLATIONS.put("下拉检查更新", "Kéo xuống để kiểm tra cập nhật");
        TRANSLATIONS.put("下载", "TẢI VỀ");
        TRANSLATIONS.put("下载内容", "Tải xuống nội dung");
        TRANSLATIONS.put("之间的行号", "giữa số dòng");
        TRANSLATIONS.put("保存", "Lưu");
        TRANSLATIONS.put("元数据校验：", "Kiểm tra metadata:");
        TRANSLATIONS.put("全部", "Tất cả");
        TRANSLATIONS.put("全部替换", "Thay thế tất cả");
        TRANSLATIONS.put("共 ", "Tổng ");
        TRANSLATIONS.put("关于", "Giới thiệu");
        TRANSLATIONS.put("关于 chromix", "Giới thiệu chromix");
        TRANSLATIONS.put("关闭", "Đóng");
        TRANSLATIONS.put("写回草稿失败：", "Không ghi lại bản nháp:");
        TRANSLATIONS.put("删除", "Xóa");
        TRANSLATIONS.put("功能", "Tính năng");
        TRANSLATIONS.put("区分大小写", "Phân biệt hoa thường");
        TRANSLATIONS.put("取消", "Hủy");
        TRANSLATIONS.put("在 GitHub 上查看源代码", "Xem mã nguồn trên GitHub");
        TRANSLATIONS.put("备份与恢复", "Sao lưu và khôi phục");
        TRANSLATIONS.put("已修改 · ", "Đã sửa đổi · ");
        TRANSLATIONS.put("已关闭", "Đã tắt");
        TRANSLATIONS.put("已启用", "Đã bật");
        TRANSLATIONS.put("已展开", "Đã mở rộng");
        TRANSLATIONS.put("已收起", "Đã thu gọn");
        TRANSLATIONS.put("已选中", "Đã chọn");
        TRANSLATIONS.put("广告拦截", "Chặn quảng cáo");
        TRANSLATIONS.put("匹配", "Khớp");
        TRANSLATIONS.put("已拦截", "Đã chặn");
        TRANSLATIONS.put("当前页面已启用", "Trang hiện tại đã bật");
        TRANSLATIONS.put("开放源代码许可", "Giấy phép mã nguồn mở");
        TRANSLATIONS.put("当前脚本修改尚未保存，关闭后将丢失本次更改。", "Script hiện tại chưa được lưu; đóng sẽ mất các thay đổi trong lần này.");
        TRANSLATIONS.put("待重启", "Chờ khởi động lại");
        TRANSLATIONS.put("快捷入口", "Lối tắt");
        TRANSLATIONS.put("打开", "Mở");
        TRANSLATIONS.put("打开 Chrome", "Mở Chrome");
        TRANSLATIONS.put("授权 Chrome 作用域", "Cấp quyền phạm vi Chrome");
        TRANSLATIONS.put("提示：暂不支持 ", "Gợi ý: Chưa hỗ trợ ");
        TRANSLATIONS.put("搜索", "Tìm kiếm");
        TRANSLATIONS.put("撤销", "Hoàn tác");
        TRANSLATIONS.put("放弃", "Bỏ qua");
        TRANSLATIONS.put("放弃未保存的修改？", "Bỏ các thay đổi chưa lưu?");
        TRANSLATIONS.put("数据管理", "Quản lý dữ liệu");
        TRANSLATIONS.put("无法打开链接：", "Không mở được liên kết:");
        TRANSLATIONS.put("暂无记录", "Chưa có bản ghi");
        TRANSLATIONS.put("替换", "Thay thế");
        TRANSLATIONS.put("替换为", "Thay thế bằng");
        TRANSLATIONS.put("替换当前匹配", "Thay thế kết quả khớp hiện tại");
        TRANSLATIONS.put("查找与替换", "Tìm và thay thế");
        TRANSLATIONS.put("查找内容", "Nội dung cần tìm");
        TRANSLATIONS.put("查看本应用所使用的第三方开源库及其许可证信息", "Xem các thư viện mã nguồn mở bên thứ ba và thông tin giấy phép được ứng dụng sử dụng");
        TRANSLATIONS.put("查看源代码", "Xem mã nguồn");
        TRANSLATIONS.put("查看项目主页：", "Xem trang chủ dự án:");
        TRANSLATIONS.put("检查软件更新和新功能", "Kiểm tra cập nhật phần mềm và tính năng mới");
        TRANSLATIONS.put("模块已更新，重启 Chrome 后完整生效", "Mô-đun đã được cập nhật; khởi động lại Chrome để có hiệu lực đầy đủ");
        TRANSLATIONS.put("模块已激活", "Mô-đun đã được kích hoạt");
        TRANSLATIONS.put("模块日志", "Nhật ký mô-đun");
        TRANSLATIONS.put("模块未激活", "Mô-đun chưa được kích hoạt");
        TRANSLATIONS.put("模块状态异常", "Trạng thái mô-đun bất thường");
        TRANSLATIONS.put("正则表达式", "Biểu thức chính quy");
        TRANSLATIONS.put("正则错误", "Lỗi biểu thức chính quy");
        TRANSLATIONS.put("正在检测", "Đang kiểm tra");
        TRANSLATIONS.put("正在读取脚本…", "Đang đọc script…");
        TRANSLATIONS.put("正在连接 Xposed 框架…", "Đang kết nối khung Xposed…");
        TRANSLATIONS.put("正式版 ", "Bản chính thức ");
        TRANSLATIONS.put("测试版 ", "Bản thử nghiệm ");
        TRANSLATIONS.put("添加", "Thêm");
        TRANSLATIONS.put("热重载已推迟", "Đã hoãn tải lại nóng");
        TRANSLATIONS.put("用户脚本", "Script người dùng");
        TRANSLATIONS.put("确定", "Đồng ý");
        TRANSLATIONS.put("立即刷新", "Làm mới ngay");
        TRANSLATIONS.put("继续编辑", "Tiếp tục sửa");
        TRANSLATIONS.put("编辑", "Sửa");
        TRANSLATIONS.put("编辑脚本", "Sửa script");
        TRANSLATIONS.put("网络与下载", "Mạng và tải xuống");
        TRANSLATIONS.put("自动换行", "Tự động xuống dòng");
        TRANSLATIONS.put("获取更新", "Nhận cập nhật");
        TRANSLATIONS.put("行", "dòng");
        TRANSLATIONS.put("行号", "Số dòng");
        TRANSLATIONS.put("设置", "Cài đặt");
        TRANSLATIONS.put("请在 LSPosed 管理器中激活模块并勾选 Chrome", "Hãy kích hoạt mô-đun trong trình quản lý LSPosed và chọn Chrome");
        TRANSLATIONS.put("请输入 1 到 ", "Nhập từ 1 đến ");
        TRANSLATIONS.put("请输入有效行号", "Nhập số dòng hợp lệ");
        TRANSLATIONS.put("读取脚本失败：", "Không đọc được script:");
        TRANSLATIONS.put("调试", "Gỡ lỗi");
        TRANSLATIONS.put("跳转", "Đi đến");
        TRANSLATIONS.put("跳转到行", "Đi đến dòng");
        TRANSLATIONS.put("运行环境", "Môi trường chạy");
        TRANSLATIONS.put("返回", "Quay lại");
        TRANSLATIONS.put("重做", "Làm lại");
        TRANSLATIONS.put("隐藏桌面图标", "Ẩn biểu tượng trên màn hình");
        TRANSLATIONS.put("页面打开失败：", "Không mở được trang:");
        TRANSLATIONS.put("CocCoc-lite", "Chế độ CocCoc-lite");
        TRANSLATIONS.put("启用 CocCoc-style 模式", "Bật chế độ kiểu CocCoc");
        TRANSLATIONS.put("一键启用推荐规则、Vietnamese filters 与 tracking protection", "Bật các rule đề xuất, filter tiếng Việt và bảo vệ tracking bằng một chạm");
        TRANSLATIONS.put("允许可接受广告", "Cho phép quảng cáo chấp nhận được");
        TRANSLATIONS.put("加载 Acceptable Ads exception list；默认关闭", "Tải danh sách ngoại lệ Acceptable Ads; mặc định tắt");
        TRANSLATIONS.put("每个网站的 shield 可在当前页开关；自定义 rule 与 site exceptions 不丢失", "Shield của từng trang có thể bật/tắt ở trang hiện tại; custom rule và site exceptions không bị mất");
        TRANSLATIONS.put("下载器没有可用的打开入口，显示 Chrome 下载内容", "Trình tải xuống không có cổng mở nào khả dụng, hiển thị nội dung tải xuống của Chrome");
        TRANSLATIONS.put("仅清空请求", "Chỉ xóa yêu cầu");
        TRANSLATIONS.put("从 URL 导入", "Nhập từ URL");
        TRANSLATIONS.put("保存修改", "Lưu thay đổi");
        TRANSLATIONS.put("允许 GM_cookie 访问 HttpOnly Cookie", "Cho phép GM_cookie truy cập Cookie HttpOnly");
        TRANSLATIONS.put("允许局域网连接", "Cho phép kết nối LAN");
        TRANSLATIONS.put("允许执行页面 JS", "Cho phép chạy JS trên trang");
        TRANSLATIONS.put("允许此脚本访问 HttpOnly Cookie", "Cho phép script này truy cập Cookie HttpOnly");
        TRANSLATIONS.put("删除所选", "Xóa mục đã chọn");
        TRANSLATIONS.put("删除所选 ", "Xóa mục đã chọn");
        TRANSLATIONS.put("刷新", "Làm mới");
        TRANSLATIONS.put("刷新页面后生效；已运行脚本需刷新停止", "Có hiệu lực sau khi tải lại trang; cần tải lại để dừng các script đang chạy");
        TRANSLATIONS.put("剪贴板为空", "Bảng nhớ tạm trống");
        TRANSLATIONS.put("加载更多日志", "Tải thêm nhật ký");
        TRANSLATIONS.put("匹配的网页将跳过运行此脚本，保存后刷新网页生效", "Các trang web khớp sẽ bỏ qua việc chạy script này. Sau khi lưu, hãy tải lại trang web để có hiệu lực.");
        TRANSLATIONS.put("原因：回调发生在主线程，请重启 Chrome 生效", "Lý do: Gọi lại xảy ra trong luồng chính, vui lòng khởi động lại Chrome để có hiệu lực");
        TRANSLATIONS.put("原因：模块正忙或停留在设置页，请重启 Chrome 生效", "Lý do: Mô-đun đang bận hoặc đang ở trang cài đặt, vui lòng khởi động lại Chrome để áp dụng");
        TRANSLATIONS.put("可仅清空网络请求记录以保留错误与脚本输出，或清空全部日志。", "Bạn có thể chỉ xóa các bản ghi yêu cầu mạng để giữ lại các lỗi và đầu ra của script, hoặc xóa toàn bộ nhật ký.");
        TRANSLATIONS.put("可直接粘贴到支持远程 HTTP MCP 的客户端配置中；屏幕已脱敏，复制时包含完整令牌。", "Có thể dán trực tiếp vào cấu hình máy khách hỗ trợ MCP HTTP từ xa; màn hình đã được ẩn thông tin nhạy cảm, khi sao chép sẽ bao gồm mã thông báo đầy đủ.");
        TRANSLATIONS.put("向下拖动关闭", "Kéo xuống để đóng");
        TRANSLATIONS.put("启用 MCP 服务", "Bật dịch vụ MCP");
        TRANSLATIONS.put("启用此订阅", "Bật nguồn đăng ký này");
        TRANSLATIONS.put("命令未执行：页面已变化、脚本已停用或回调异常", "Lệnh không được thực thi: Trang đã thay đổi, script đã bị vô hiệu hóa hoặc xảy ra ngoại lệ khi gọi lại");
        TRANSLATIONS.put("复制 ADB 命令", "Sao chép lệnh ADB");
        TRANSLATIONS.put("复制 HTTP 地址", "Sao chép địa chỉ HTTP");
        TRANSLATIONS.put("复制 MCP JSON", "Sao chép MCP JSON");
        TRANSLATIONS.put("复制报告", "Sao chép báo cáo");
        TRANSLATIONS.put("复制详情", "Sao chép thông tin chi tiết");
        TRANSLATIONS.put("导出", "Xuất");
        TRANSLATIONS.put("导出 .log 诊断日志", "Xuất nhật ký chẩn đoán .log");
        TRANSLATIONS.put("导出备份", "Xuất bản sao lưu");
        TRANSLATIONS.put("已保存到自定义规则，正在加载新规则", "Đã lưu vào quy tắc tùy chỉnh, đang tải quy tắc mới");
        TRANSLATIONS.put("已保存，刷新网页后生效", "Đã lưu, sẽ có hiệu lực sau khi tải lại trang web");
        TRANSLATIONS.put("已删除订阅", "Đã xóa đăng ký");
        TRANSLATIONS.put("已删除，", "Đã xóa, ");
        TRANSLATIONS.put("已在 LSPosed 发起 Chrome 作用域授权请求", "Đã gửi yêu cầu cấp quyền phạm vi Chrome trong LSPosed");
        TRANSLATIONS.put("已导出", "Đã xuất");
        TRANSLATIONS.put("已授权 Chrome 作用域", "Phạm vi Chrome đã được cấp quyền");
        TRANSLATIONS.put("已清空全部日志", "Đã xóa tất cả nhật ký");
        TRANSLATIONS.put("已清空网络请求记录", "Đã xóa lịch sử yêu cầu mạng");
        TRANSLATIONS.put("已选 ", "Đã chọn ");
        TRANSLATIONS.put("广告拦截设置", "Cài đặt chặn quảng cáo");
        TRANSLATIONS.put("当前没有失败项", "Hiện tại không có mục thất bại");
        TRANSLATIONS.put("当前网址过长或格式特殊，请填写需要排除的路径", "URL hiện tại quá dài hoặc có định dạng đặc biệt, vui lòng điền đường dẫn cần loại trừ");
        TRANSLATIONS.put("当前页面暂无拦截记录", "Trang hiện tại chưa có bản ghi chặn");
        TRANSLATIONS.put("录制网络请求", "Ghi lại yêu cầu mạng");
        TRANSLATIONS.put("恢复", "Khôi phục");
        TRANSLATIONS.put("恢复备份", "Khôi phục bản sao lưu");
        TRANSLATIONS.put("恢复数据备份", "Khôi phục bản sao lưu dữ liệu");
        TRANSLATIONS.put("手动标记元素", "Đánh dấu phần tử thủ công");
        TRANSLATIONS.put("拖动移动，点击展开或收起元素选择器", "Kéo để di chuyển, nhấp để mở rộng hoặc thu gọn bộ chọn phần tử");
        TRANSLATIONS.put("拦截记录", "Bản ghi chặn");
        TRANSLATIONS.put("按来源筛选", "Lọc theo nguồn");
        TRANSLATIONS.put("按来源筛选日志", "Lọc nhật ký theo nguồn");
        TRANSLATIONS.put("搜索标题、网址、规则、脚本名或详情", "Tìm kiếm tiêu đề, URL, quy tắc, tên script hoặc chi tiết");
        TRANSLATIONS.put("搜索网址、类型或命中规则", "Tìm kiếm URL, loại hoặc quy tắc trúng");
        TRANSLATIONS.put("操作失败", "Thao tác thất bại");
        TRANSLATIONS.put("无法打开 Chrome", "Không thể mở Chrome");
        TRANSLATIONS.put("无法打开下载器，继续使用 Chrome 下载", "Không mở được trình tải xuống; dùng Chrome để tải");
        TRANSLATIONS.put("暂无站点例外", "Chưa có trang web ngoại lệ");
        TRANSLATIONS.put("暂无自定义规则", "Chưa có quy tắc tùy chỉnh");
        TRANSLATIONS.put("未找到 Chrome 启动入口", "Không tìm thấy cổng khởi chạy Chrome");
        TRANSLATIONS.put("正在下载更新…", "Đang tải xuống bản cập nhật…");
        TRANSLATIONS.put("正在下载脚本…", "Đang tải xuống script…");
        TRANSLATIONS.put("正在准备备份…", "Đang chuẩn bị sao lưu…");
        TRANSLATIONS.put("测试报告已复制", "Báo cáo kiểm tra đã được sao chép");
        TRANSLATIONS.put("系统下载任务创建失败", "Không tạo được tác vụ tải hệ thống");
        TRANSLATIONS.put("系统下载任务创建失败，继续使用 Chrome 下载", "Không tạo được tác vụ tải hệ thống; dùng Chrome để tải");
        TRANSLATIONS.put("系统下载器不可用，继续使用 Chrome 下载", "Trình tải hệ thống không khả dụng; dùng Chrome để tải");
        TRANSLATIONS.put("重启后保持开启与固定令牌", "Giữ bật và token cố định sau khi khởi động lại");
        TRANSLATIONS.put("今天", "Hôm nay");
        TRANSLATIONS.put("全部来源", "Tất cả nguồn");
        TRANSLATIONS.put("命中规则", "Quy tắc khớp");
        TRANSLATIONS.put("日志", "nhật ký");
        TRANSLATIONS.put("昨天", "Hôm qua");
        TRANSLATIONS.put("暂无", "Chưa có");
        TRANSLATIONS.put("暂无模块日志", "Chưa có nhật ký mô-đun");
        TRANSLATIONS.put("未提供", "Không được cung cấp");
        TRANSLATIONS.put("未能定位", "Không thể xác định");
        TRANSLATIONS.put("来源", "Nguồn");
        TRANSLATIONS.put("没有匹配的日志", "Không có nhật ký khớp");
        TRANSLATIONS.put("添加脚本", "Thêm script");
        TRANSLATIONS.put("清空", "Xóa");
        TRANSLATIONS.put("清空全部", "Xóa tất cả");
        TRANSLATIONS.put("清空日志", "Xóa nhật ký");
        TRANSLATIONS.put("用户脚本界面打开失败，请检查模块日志", "Không mở được giao diện script; hãy kiểm tra nhật ký mô-đun");
        TRANSLATIONS.put("确认重置", "Xác nhận đặt lại");
        TRANSLATIONS.put("立即更新", "Cập nhật ngay");
        TRANSLATIONS.put("第", "số");
        TRANSLATIONS.put("管理用户脚本", "Quản lý script người dùng");
        TRANSLATIONS.put("粘贴完整 .user.js 源码（含元数据块）", "Dán toàn bộ source .user.js, kể cả khối metadata");
        TRANSLATIONS.put("编辑器通道已断开且脚本过大，请复制源码后重新打开", "Kênh trình soạn thảo đã ngắt và script quá lớn; hãy copy source rồi mở lại");
        TRANSLATIONS.put("网络请求", "Yêu cầu mạng");
        TRANSLATIONS.put("脚本输出", "Đầu ra script");
        TRANSLATIONS.put("自动刷新未就绪，请手动刷新页面", "Tự động làm mới chưa sẵn sàng; hãy làm mới trang");
        TRANSLATIONS.put("自定义规则", "Quy tắc tùy chỉnh");
        TRANSLATIONS.put("覆盖更新：将替换脚本源码，保留已保存的脚本数据、启用状态和网站规则。", "Cập nhật ghi đè: thay source script, giữ dữ liệu đã lưu, trạng thái bật và quy tắc trang web.");
        TRANSLATIONS.put("警告", "Cảnh báo");
        TRANSLATIONS.put("订阅来源", "Nguồn đăng ký");
        TRANSLATIONS.put("设置保存失败", "Không lưu được cài đặt");
        TRANSLATIONS.put("请先启用至少一个订阅后再更新", "Hãy bật ít nhất một nguồn đăng ký trước khi cập nhật");
        TRANSLATIONS.put("请在 LSPosed 管理器中为 chromix 勾选 Chrome 作用域", "Hãy chọn phạm vi Chrome cho chromix trong trình quản lý LSPosed");
        TRANSLATIONS.put("请手动刷新当前页面", "Hãy làm mới trang hiện tại");
        TRANSLATIONS.put("请至少勾选一项导出内容", "Hãy chọn ít nhất một nội dung để xuất");
        TRANSLATIONS.put("请输入", "Hãy nhập");
        TRANSLATIONS.put("请输入 CSS 选择器，或点击重选", "Hãy nhập CSS selector hoặc bấm chọn lại");
        TRANSLATIONS.put("较早", "Trước đó");
        TRANSLATIONS.put("输入用户脚本的在线直链，下载并预览后再安装", "Nhập link trực tiếp của script online; tải và xem trước rồi cài đặt");
        TRANSLATIONS.put("选择", "Chọn");
        TRANSLATIONS.put("选择器不能为空", "Selector không được để trống");
        TRANSLATIONS.put("选择新建或导入用户脚本的方式", "Chọn cách tạo mới hoặc import script người dùng");
        TRANSLATIONS.put("通过 USB / 无线 ADB 转发本机抽象套接字，无需开放局域网端口；复制时包含完整令牌。", "Chuyển tiếp socket cục bộ qua USB / ADB không dây; không cần mở port LAN; bản copy bao gồm token đầy đủ.");
        TRANSLATIONS.put("重新检查", "Kiểm tra lại");
        TRANSLATIONS.put("重置 MCP 访问令牌？", "Đặt lại token truy cập MCP?");
        TRANSLATIONS.put("重置令牌", "Đặt lại token");
        TRANSLATIONS.put("重置后会立刻生成新令牌，当前已连接的 AI 客户端需要更新配置才能继续连接。", "Sau khi đặt lại, token mới được tạo ngay; các AI client đang kết nối cần cập nhật cấu hình để tiếp tục.");
        TRANSLATIONS.put("错误", "Lỗi");
    }

    private record PatternRule(Pattern pattern, String replacement) { }

    /** Rendered forms produced by concatenated Chinese UI + runtime values. */
    private static final PatternRule[] PATTERNS = {
            new PatternRule(Pattern.compile("^匹配 (\\d+)$"), "Khớp $1"),
            new PatternRule(Pattern.compile("^匹配 (\\d+) · 当前页面已启用$"), "Khớp $1 · Trang hiện tại đã bật"),
            new PatternRule(Pattern.compile("^已拦截 (\\d+)$"), "Đã chặn $1"),
            new PatternRule(Pattern.compile("^已拦截 (\\d+) · (.*)$"), "Đã chặn $1 · $2"),
            new PatternRule(Pattern.compile("^已选 (\\d+) / (\\d+)(.*)$"), "Đã chọn $1 / $2$3"),
            new PatternRule(Pattern.compile("^已选 (\\d+) / (\\d+)$"), "Đã chọn $1 / $2"),
            new PatternRule(Pattern.compile("^删除所选 (\\d+)(.*)$"), "Xóa $1 đã chọn$2"),
            new PatternRule(Pattern.compile("^共 (\\d+) 行$"), "Tổng $1 dòng"),
            new PatternRule(Pattern.compile("^(.*) 行 · (.*)$"), "$1 dòng · $2"),
            new PatternRule(Pattern.compile("^(.*) 字符$"), "$1 ký tự"),
            new PatternRule(Pattern.compile("^操作失败：(.*)$"), "Thao tác thất bại: $1"),
            new PatternRule(Pattern.compile("^页面打开失败：(.*)$"), "Không mở được trang: $1"),
            new PatternRule(Pattern.compile("^读取脚本失败：(.*)$"), "Không đọc được script: $1"),
            new PatternRule(Pattern.compile("^元数据校验：(.*)$"), "Kiểm tra metadata: $1"),
            new PatternRule(Pattern.compile("^提示：暂不支持 (.*)$"), "Gợi ý: Chưa hỗ trợ $1"),
            new PatternRule(Pattern.compile("^无法打开链接：(.*)$"), "Không mở được liên kết: $1"),
            new PatternRule(Pattern.compile("^查看项目主页：(.*)$"), "Xem trang chủ dự án: $1"),
            new PatternRule(Pattern.compile("^更新于 (.*)$"), "Cập nhật $1"),
            new PatternRule(Pattern.compile("^本地源码更新时间：(.*)$"), "Thời điểm cập nhật mã nguồn cục bộ: $1"),
    };

    /** Return Vietnamese for known original or rendered Chinese; preserve unknown/user content. */
    public static String t(String value) {
        if (value == null) return null;
        String direct = TRANSLATIONS.get(value);
        if (direct != null) return direct;
        for (PatternRule rule : PATTERNS) {
            Matcher matcher = rule.pattern().matcher(value);
            if (matcher.matches()) return matcher.replaceFirst(rule.replacement());
        }
        return value;
    }

    /** Format a Vietnamese/original key with runtime values after translating the pattern. */
    public static String tf(String value, Object... args) {
        if (value == null) return null;
        return java.text.MessageFormat.format(t(value), args);
    }

    private Vi() { }
}
