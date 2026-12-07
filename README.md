# LeDatFunnel

Analytics nhẹ disk kiểu **Roblox Funnel** cho mạng Paper + **LeDatPlatform**, tập trung chẩn đoán *vì sao người chơi không chơi / bỏ game ở đâu*.

## Sáu trụ cột chẩn đoán sâu + 32 Auto-Hook Bytecode

1. **Roblox-Style Funnels (`ONBOARDING` & `SESSION`) + Phân Bố Tốc Độ Bước + 32 Auto-Hooks:** Tự động phát hiện và gắn `MethodHandle` / O(1) RAM poll cho:
   - *Onboarding, Lobby & Progression:* `TurtleTutorial`, `TuTienCore`, `LeDatRNG`, `BM-Onboarding`, `MAT-Tutorial`, `AuthMe` (Lobby), `LeDatSignLobby` (6 bước Điểm danh + Discord + Referral + Vòng quay), `SuperiorSkyblock2`, `LeDatIslandSSB`, `LeDatIsland` (`LeDatIslandApi`), `BoxmineCore`.
   - *Monetization, Topup & Economy:* `LeDatTopup` (`AutoTopupBankingApi` 5 bước + đơn hết hạn/hủy/thiếu tiền), `LeDatChuyenXuLobby`/`Backend`, `PlayerPoints`, `ShopGUIPlus`, `LeDatShop`, `AxTrade`, `AxAuctions`.
   - *Gameplay, KOTH, AFK & Menu:* `zMenu`, `DeluxeMenus`, `FancyNpcs`, `LeDatStages`, `LeDatDungeon206`, `BF-Dungeon`, `LeDatAxKoth`, `LeDatSuperAFK`/`LeDatAFKZone`, `LeDatQuests`, `LeDatBattlePass`, `ExcellentCrates`, `TurtleGiftCode`, `LeDatKits`.
   - *Exclusion & Anti-Skew:* `LeDatClone-Backend` / `TurtleClone` (`FakePlayerExclusionApi.isFake`).
2. **Roblox-Style Cohort Segmentation (`fn_segment_day`):** So sánh song song **Active Users**, **Thời lượng phiên TB**, **Tỉ lệ thoát <5p**, **D1/D7 Retention** và **Payer Conversion %** trên 5 chiều (`Java vs Bedrock`, `Free vs Payer vs Repeat Payer`, `Organic vs Referred`, `Discord Linked`, `Check-In Streak 0/1-6/7+`) với PDC v4 (34B).
3. **Retention Dài Hạn D1 / D3 / D7 / D14 / D30 & Phân Bố Tốc Độ Bước (`<1m / 1-5m / >5m`):** Tự động migrate `ALTER TABLE ADD COLUMN` an toàn trên SQLite/MySQL cũ.
4. **PlayerPoints Economy & Velocity (`fn_econ_day`):** Đo nguồn kiếm **Free**, **Nạp**, **Sink** xuyên cụm, tốc độ **`PP / active player-hour`** và **Sink Ratio %**.
5. **Feature Adoption, Menu Breadcrumbs & Friction (`fn_feature_day`):** Hỗ trợ trigger `menu-open`, bối cảnh thoát (`friction:quit_after:<menu>`), lỗi nạp/điểm danh/đảo/gõ sai lệnh.
6. **Bản đồ nhiệt Server (`PRESENCE`, `DEATH`, `QUIT_ALL`, `QUIT_NEWBIE`, `KILL`):** `0` bảng per-player; kết quả benchmark 500–700 DAU/ngày giữ DB ~1.4–1.5 MB/năm (retained).

## Lệnh chính

- `/funnel` — Mở Dashboard GUI (Java Inventory GUI 7 mục / Dialog / Bedrock SimpleForm)
- `/funnel stats <funnel> [7d|30d|90d]` — Xem chi tiết phễu & phân bố tốc độ bước
- `/funnel churn [7d|30d|90d] [new|returning|all]` — Xem lý do thoát, 5p đầu & D1/D3/D7/D14/D30
- `/funnel features [7d|30d|90d] [adoption|friction]` — Top tính năng sử dụng & rào cản/lỗi
- `/funnel economy [7d|30d|90d] [all|free|paid|spend]` — Xem tốc độ kiếm/tiêu PlayerPoints & top nguồn/sink
- `/funnel segments [7d|30d|90d] [platform|monetization|acquisition|discord|checkin]` — So sánh các phân khúc kiểu Roblox
- `/funnel hooks` — Xem trạng thái 32 auto-hook trên server hiện tại
- `/funnel heatmap <world> [quit_newbie|quit|death|presence|kill] [7d|14d|30d]` — Top điểm nóng
- `/funnel step <player> <funnel> <step>` — Kích hoạt bước funnel từ console/plugin khác
- `/funnel grafana` — Xuất bộ file cấu hình Grafana (`readonly-user.sql`, `datasource.yml`, `ledatfunnel-dashboard.json`)
- `/funnel debug` / `/funnel reload`

## Build

Đặt 2 file API cục bộ vào `libs/` (`ledat-platform-api-1.0.0.jar` và `TurtleTutorial-api.jar`), rồi chạy với JDK 21:

```powershell
.\gradlew.bat build "-PledatApiJar=libs/ledat-platform-api-1.0.0.jar"
```
