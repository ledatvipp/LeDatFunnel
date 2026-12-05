# LeDatFunnel

Analytics nhẹ disk kiểu **Roblox Funnel** cho mạng Paper + **LeDatPlatform**, tập trung chẩn đoán *vì sao người chơi không chơi / bỏ game ở đâu*.

## Bốn trụ cột chẩn đoán

1. **Roblox-Style Funnels (`ONBOARDING` & `SESSION`):** Theo dõi hành trình theo bước (tự động từ `TurtleTutorial`, trigger config thuần Paper O(1), `/funnel step`, hoặc `FunnelApi`), phát hiện điểm nghẽn và số lượt thoát ngay tại từng bước.
2. **Chẩn đoán thoát game & 5 phút đầu:** Phân tách Người mới / Người cũ theo 5 nhóm thời lượng phiên (`<1m`..`>60m`), 7 ngữ cảnh thoát (Resource Pack, Kick/Timeout, chết PvP/PvE, đứng im ở Spawn, kẹt Funnel) và checklist 5 phút đầu.
3. **Bản đồ nhiệt Server (`PRESENCE`, `DEATH`, `QUIT_ALL`, `QUIT_NEWBIE`, `KILL`):** Giới hạn bán kính spawn cho `PRESENCE`, trần số ô/world/ngày, tự dọn theo chu kỳ, kèm click dịch chuyển an toàn từ GUI.
4. **Retention rút gọn (D1 / D3 / D7):** Lưu bitmask ngày và trạng thái chống đếm trùng ngay trong **Player PDC** (`0` dòng per-player trong MySQL, ~9–12 MB/năm).

## Lệnh chính

- `/funnel` — Mở Dashboard GUI (Java Inventory GUI / Dialog / Bedrock SimpleForm)
- `/funnel stats <funnel> [7d|30d|90d]` — Xem chi tiết phễu qua chat/console
- `/funnel churn [7d|30d|90d] [new|returning|all]` — Xem lý do thoát & 5 phút đầu
- `/funnel heatmap <world> [quit_newbie|quit|death|presence|kill] [7d|14d|30d]` — Top điểm nóng
- `/funnel step <player> <funnel> <step>` — Kích hoạt bước funnel từ console/plugin khác
- `/funnel grafana` — Xuất bộ file cấu hình Grafana (`readonly-user.sql`, `datasource.yml`, `ledatfunnel-dashboard.json`)
- `/funnel debug` / `/funnel reload`

## Build

Đặt 2 file API cục bộ vào `libs/` (`ledat-platform-api-1.0.0.jar` và `TurtleTutorial-api.jar`), rồi chạy với JDK 21:

```powershell
.\gradlew.bat build "-PledatApiJar=libs/ledat-platform-api-1.0.0.jar"
```
