# LeDatFunnel — Technical Plan v3

> **Analytics chẩn đoán hành vi người chơi kiểu Roblox Funnel cho cụm IS7MC** (BoxPvP, Survival, SkyRNG, Tu Tiên, Lobby…).
> **Triết lý v3:** Không lưu bảng chi tiết từng người chơi — lưu trạng thái chống trùng trong Player PDC, chỉ ghi số liệu tổng hợp theo ngày vào DB (~9–12 MB/năm), bỏ hoàn toàn tracking Online/Peak/Sức khỏe server, tập trung 100% vào việc tìm **vì sao người chơi không chơi / bỏ game ở đâu**.

| Mục | Giá trị |
|---|---|
| Project | `C:\Users\hp\IdeaProjects\LeDatFunnel` |
| Package | `com.ledat.funnel` |
| Stack | Paper API 1.21.4 (`compileOnly`) · Java 21 · Gradle Kotlin DSL · `ledat-platform-api` (`compileOnly`, không shade) |
| Phụ thuộc | `depend: [LeDatPlatform]` · `softdepend: [TurtleTutorial]` |
| Theme | `standard` (`prefix: ""`) · languages `vi_VN` (mặc định) + `en_US` |
| Folia | `folia-supported: false` (chưa test) |

---

## 1. Bốn trụ cột dữ liệu (Đã chốt v3)

1. **Roblox-Style Funnels (`fn_funnel_day`):**
   - `ONBOARDING` (1 lần/đời, lưu dấu trong PDC, gán theo `cohort_day` bước 1 — tự động từ `TurtleTutorial` hoặc config).
   - `SESSION` (Repeatable/Custom kiểu Roblox, theo dõi từng lượt trong RAM với timeout — đo tính năng lặp lại).
   - Trigger sẵn từ Paper API O(1): `first-join`, `join`, `world-enter`, `command`, `external`, `block-break`, `mob-kill`, `player-kill`, `death`, `playtime-reached`, kèm `/funnel step` và `FunnelApi`.
2. **Chẩn đoán lý do thoát game & 5 phút đầu (`fn_quit_day` + `fn_cohort_day`):**
   - Phân tách `NEW` vs `RETURNING`, chia 5 nhóm thời lượng (`<1p`, `1–5p`, `5–15p`, `15–60p`, `>60p`).
   - 7 ngữ cảnh thoát theo thứ tự ưu tiên: `RESOURCE_PACK_FAIL`, `KICKED_OR_TIMEOUT`, `QUIT_AFTER_PVP_DEATH`, `QUIT_AFTER_PVE_DEATH`, `ZERO_PROGRESS_IDLE`, `STUCK_IN_FUNNEL`, `NORMAL`.
   - Checklist 5 phút đầu của người mới: `m5_moved_spawn`, `m5_engaged`, `m5_used_cmd_gui`, `m5_early_death`.
3. **Bản đồ nhiệt Server (`fn_heat`):**
   - Lớp: `PRESENCE` (mẫu 30s, mặc định giới hạn bán kính 512 block quanh spawn hoặc theo cấu hình world), `DEATH`, `QUIT_ALL`, `QUIT_NEWBIE`, tùy chọn `KILL`.
   - Trần cứng `max-cells-per-world-per-day` (4000) và tự dọn sau `keep-heat-days` (14 ngày).
   - Xem trong game (Top điểm nóng + click TP an toàn) và bản đồ 2D trên Grafana.
4. **Retention rút gọn D1/D3/D7 (`fn_cohort_day`):**
   - Lưu `firstDay` + `retentionMask` trong Player PDC (`ledatfunnel:state`), Legacy Veteran Guard (`hasPlayedBefore()`) để không làm nhiễu số liệu khi cài giữa mùa.
   - Cộng tổng vào `fn_cohort_day(server_id, first_day)` khi quay lại đúng ngày D+1 / D+3 / D+7.

---

## 2. Schema SQL (5 bảng tổng hợp, 0 dòng per-player)

1. `fn_dict (id, kind, name, flags, meta)` — từ điển nén ID (`1=server`, `2=funnel`, `3=world`).
2. `fn_funnel_day (funnel_id, day, step, reached, timed, sum_secs, quit_here)` — số liệu bước phễu theo `cohort_day`/`attempt_day`.
3. `fn_cohort_day (server_id, day, new_players, d1_returned, d3_returned, d7_returned, m5_moved_spawn, m5_engaged, m5_used_cmd_gui, m5_early_death)` — 1 dòng/server/ngày.
4. `fn_quit_day (server_id, day, segment, dur_bucket, reason, quits)` — ma trận lý do thoát.
5. `fn_heat (world_id, day, kind, cx, cz, hits)` — bản đồ nhiệt rolling 14 ngày.

---

## 3. Giao diện & Lộ trình

- **Phase 1 — Core Tracking, Storage & CLI:**
  - Khung Gradle + 6 template (`MenuNavigator`, `MenuView`, `MenuItems`, `MenuLayouts`, `SoundPalette`, `Palette`).
  - `FunnelApi`, `model/`, `core/` (`RetentionMath`, `PlayerPdcCodec`, `FunnelRules`, `QuitClassifier`, `HeatmapMath`, `InsightRules`, `Counters`, `FunnelConfig`).
  - `FunnelRepository` (MySQL + SQLite), `TrackingService`, `FlushService`, `MaintenanceService`, Listeners + `TutorialHook`.
  - `/funnel stats|churn|heatmap|step|debug|reload` + JUnit 5 + SQLite integration test + 3 script kiểm tra.
- **Phase 2 — GUI Dashboard, Dialog, Bedrock & Grafana:**
  - `ReportService` (cache 60s), `FunnelMenus` (`hub`, `list`, `detail`, `churn`, `heatmap`, `hotspots` + safe TP), `FilterDialog`, `HelpDialog`, `BedrockMenus`.
  - `GrafanaExporter` + template pack (`readonly-user.sql`, `datasource.yml`, `ledatfunnel-dashboard.json`) + `/funnel grafana`.
