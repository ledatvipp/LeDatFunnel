# LeDatFunnel

Analytics nhẹ disk kiểu **Roblox Funnel** cho mạng Paper + **LeDatPlatform**, tập trung chẩn đoán *vì sao người chơi không chơi / bỏ game ở đâu*.

## Bốn trụ cột chẩn đoán + Auto-Hook Bytecode

1. **Roblox-Style Funnels (`ONBOARDING` & `SESSION`) + 14 Auto-Hooks (Zero Extra Deps):** Tự động phát hiện và gắn `MethodHandle` / O(1) RAM poll cho `TurtleTutorial`, `TuTienCore` (25 bước Journey + Cảnh giới/Chuyển sinh), `LeDatRNG`, `BM-Onboarding`, `MAT-Tutorial`, `AuthMe` (Lobby), `FancyNpcs`, `LeDatStages`, `LeDatDungeon206`, `LeDatQuests`, `LeDatBattlePass`, `ExcellentCrates`, `SuperiorSkyblock2`, `BoxmineCore`.
2. **Feature Adoption & Friction Signals (`fn_feature_day`):** Đo mức độ người chơi dùng từng tính năng (Crates, Quests, BattlePass, Stages, Phó bản, NPC...) và các điểm rào cản/lỗi (AuthMe sai mật khẩu, lỗi Resource Pack, kẹt quest BoxMine, gõ sai lệnh `/...`), chống đếm trùng theo ngày ngay bằng bitmask 64-bit trong Player PDC v2.
3. **Chẩn đoán thoát game & 5 phút đầu:** Phân tách Người mới / Người cũ theo 5 nhóm thời lượng phiên (`<1m`..`>60m`), 7 ngữ cảnh thoát (Resource Pack, Kick/Timeout, chết PvP/PvE, đứng im ở Spawn, kẹt Funnel) và checklist 5 phút đầu.
4. **Bản đồ nhiệt Server (`PRESENCE`, `DEATH`, `QUIT_ALL`, `QUIT_NEWBIE`, `KILL`) + Retention D1/D3/D7:** `0` bảng per-player, tổng dung lượng dự kiến ~10–14 MB/năm toàn mạng.

## Lệnh chính

- `/funnel` — Mở Dashboard GUI (Java Inventory GUI / Dialog / Bedrock SimpleForm)
- `/funnel stats <funnel> [7d|30d|90d]` — Xem chi tiết phễu qua chat/console
- `/funnel churn [7d|30d|90d] [new|returning|all]` — Xem lý do thoát & 5 phút đầu
- `/funnel features [7d|30d|90d] [adoption|friction]` — Top tính năng sử dụng & rào cản/lỗi
- `/funnel hooks` — Xem trạng thái 14 auto-hook trên server hiện tại
- `/funnel heatmap <world> [quit_newbie|quit|death|presence|kill] [7d|14d|30d]` — Top điểm nóng
- `/funnel step <player> <funnel> <step>` — Kích hoạt bước funnel từ console/plugin khác
- `/funnel grafana` — Xuất bộ file cấu hình Grafana (`readonly-user.sql`, `datasource.yml`, `ledatfunnel-dashboard.json`)
- `/funnel debug` / `/funnel reload`

## Build

Đặt 2 file API cục bộ vào `libs/` (`ledat-platform-api-1.0.0.jar` và `TurtleTutorial-api.jar`), rồi chạy với JDK 21:

```powershell
.\gradlew.bat build "-PledatApiJar=libs/ledat-platform-api-1.0.0.jar"
```
