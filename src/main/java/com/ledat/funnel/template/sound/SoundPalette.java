package com.ledat.funnel.template.sound;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import vn.ledat.platform.api.LeDatPlatformApi;
import vn.ledat.platform.api.sound.SoundCue;

/**
 * Bảng âm thanh chung của LeDat suite (nguồn: references/sound-style.md).
 *
 * <p>Mỗi cue có key cố định + giá trị mặc định. Admin override trong {@code config.yml} của
 * plugin dưới {@code sounds.cues.<key>}; nếu không có, cue mặc định ở đây được dùng làm fallback.
 * Nhờ vậy mọi plugin phát cùng một âm cho cùng một ý nghĩa.</p>
 */
public enum SoundPalette {
    // ── UI / điều hướng ───────────────────────────────────────────────
    CLICK("click", Sound.UI_BUTTON_CLICK, SoundCategory.MASTER, 0.5f, 1.4f, 60),
    OPEN("open", Sound.ITEM_BOOK_PAGE_TURN, SoundCategory.MASTER, 0.8f, 1.1f, 100),
    BACK("back", Sound.ITEM_BOOK_PAGE_TURN, SoundCategory.MASTER, 0.8f, 0.8f, 100),
    PAGE("page", Sound.ITEM_BOOK_PAGE_TURN, SoundCategory.MASTER, 0.6f, 1.4f, 80),
    TOGGLE_ON("toggle-on", Sound.BLOCK_LEVER_CLICK, SoundCategory.MASTER, 0.6f, 1.3f, 80),
    TOGGLE_OFF("toggle-off", Sound.BLOCK_LEVER_CLICK, SoundCategory.MASTER, 0.6f, 0.8f, 80),

    // ── Kết quả hành động ─────────────────────────────────────────────
    CONFIRM("confirm", Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.MASTER, 0.6f, 1.3f, 120),
    SUCCESS("success", Sound.BLOCK_AMETHYST_BLOCK_CHIME, SoundCategory.MASTER, 1.0f, 1.3f, 150),
    CANCEL("cancel", Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.MASTER, 0.6f, 0.8f, 120),
    ERROR("error", Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 0.7f, 1.0f, 150),
    DENIED("denied", Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.MASTER, 0.5f, 0.5f, 200),
    WARNING("warning", Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.MASTER, 0.7f, 0.7f, 300),
    NOTIFY("notify", Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.MASTER, 0.6f, 1.8f, 300),

    // ── Kinh tế ───────────────────────────────────────────────────────
    PURCHASE("purchase", Sound.BLOCK_NOTE_BLOCK_CHIME, SoundCategory.MASTER, 0.8f, 1.6f, 150),
    MONEY_IN("money-in", Sound.ENTITY_EXPERIENCE_ORB_PICKUP, SoundCategory.MASTER, 0.5f, 1.6f, 100),
    MONEY_OUT("money-out", Sound.ENTITY_ITEM_PICKUP, SoundCategory.MASTER, 0.5f, 0.7f, 100),

    // ── Tiến trình / phần thưởng ──────────────────────────────────────
    LEVELUP("levelup", Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.PLAYERS, 0.8f, 1.0f, 500),
    REWARD("reward", Sound.BLOCK_NOTE_BLOCK_BELL, SoundCategory.PLAYERS, 0.9f, 1.5f, 300),
    RARE_REWARD("rare-reward", Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 0.7f, 1.0f, 1000),
    UNLOCK("unlock", Sound.BLOCK_ENCHANTMENT_TABLE_USE, SoundCategory.PLAYERS, 0.8f, 1.2f, 300),
    BREAKTHROUGH("breakthrough", Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.PLAYERS, 1.0f, 1.4f, 1000),

    // ── Sự kiện / combat / cinematic ──────────────────────────────────
    COUNTDOWN("countdown", Sound.BLOCK_NOTE_BLOCK_HAT, SoundCategory.MASTER, 0.8f, 1.2f, 0),
    COUNTDOWN_END("countdown-end", Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.MASTER, 1.0f, 2.0f, 0),
    TELEPORT("teleport", Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 0.6f, 1.2f, 300),
    BOSS_SPAWN("boss-spawn", Sound.ENTITY_WITHER_SPAWN, SoundCategory.HOSTILE, 0.6f, 1.0f, 2000),
    BOSS_PHASE("boss-phase", Sound.ENTITY_ENDER_DRAGON_GROWL, SoundCategory.HOSTILE, 0.8f, 0.8f, 1000),
    BOSS_DEFEAT("boss-defeat", Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.HOSTILE, 1.0f, 0.9f, 2000),
    CUTSCENE_START("cutscene-start", Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.MASTER, 0.7f, 1.2f, 1000),
    CUTSCENE_END("cutscene-end", Sound.BLOCK_BEACON_DEACTIVATE, SoundCategory.MASTER, 0.6f, 1.2f, 1000),
    HOLOGRAM_APPEAR("hologram-appear", Sound.BLOCK_AMETHYST_CLUSTER_HIT, SoundCategory.MASTER, 0.5f, 1.6f, 150),

    // ── Cue mà platform guis() TỰ phát (override trong config của plugin) ─────────────────
    // gui-click: platform phát trước MỌI lần bấm nút → tắt (sound: none) để handler phát đúng một cue
    // ngữ nghĩa (open/back/confirm/denied…). Ba cue dưới giữ, chỉ đồng bộ âm với bảng chung.
    GUI_DENIED("gui-denied", Sound.BLOCK_NOTE_BLOCK_BASS, SoundCategory.MASTER, 0.5f, 0.5f, 200),
    GUI_ERROR("gui-error", Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 0.7f, 1.0f, 150),
    GUI_EXPIRED("gui-expired", Sound.BLOCK_NOTE_BLOCK_PLING, SoundCategory.MASTER, 0.7f, 0.7f, 300),
    // dialog-click (platform phát trước mỗi nút của Dialog native) cũng tắt bằng sound: none.
    DIALOG_ERROR("dialog-error", Sound.ENTITY_VILLAGER_NO, SoundCategory.MASTER, 0.7f, 1.0f, 150);

    private final String key;
    private final SoundCue fallback;

    SoundPalette(String key, Sound sound, SoundCategory category, float volume, float pitch, long cooldownMillis) {
        this.key = key;
        this.fallback = SoundCue.of(sound, category, volume, pitch).withCooldownMillis(cooldownMillis);
    }

    /** Key dùng trong {@code sounds.cues.<key>}. */
    public String key() {
        return key;
    }

    /** Giá trị mặc định khi config của plugin không khai báo cue này. */
    public SoundCue fallback() {
        return fallback;
    }

    /** Phát cho một người chơi (gọi trên thread của player). */
    public boolean play(LeDatPlatformApi platform, Plugin owner, Player player) {
        return platform.sounds().playCue(owner, player, key, fallback);
    }

    /** Phát tại một vị trí cho một người chơi (VFX, hologram, cutscene). Tôn trọng override trong config. */
    public boolean playAt(LeDatPlatformApi platform, Plugin owner, Player player, Location location) {
        SoundCue cue = resolve(platform, owner);
        if (!cue.enabled() || cue.sound() == null) {
            return false;
        }
        return platform.sounds().playAt(owner, player, location, cue.sound(), cue.category(), cue.volume(), cue.pitch());
    }

    /**
     * Phát <b>ngay trong tick hiện tại</b> (không qua scheduler). {@code platform.sounds().play*} đi qua entity
     * scheduler nên trễ 1 tick — không khớp được keyframe impact. Chỉ gọi khi đang ở thread của player
     * (callback click, task chạy trên entity/region của player). Không áp {@code cooldown-ms}.
     */
    public boolean playNow(LeDatPlatformApi platform, Plugin owner, Player player, Location location) {
        SoundCue cue = resolve(platform, owner);
        if (!cue.enabled() || cue.sound() == null || !player.isOnline()) {
            return false;
        }
        player.playSound(location == null ? player.getLocation() : location, cue.sound(), cue.category(), cue.volume(), cue.pitch());
        return true;
    }

    /** Cue thực tế: {@code sounds.cues.<key>} trong config của plugin, thiếu thì dùng {@link #fallback()}. */
    public SoundCue resolve(LeDatPlatformApi platform, Plugin owner) {
        ConfigurationSection section = owner.getConfig().getConfigurationSection("sounds.cues." + key);
        return platform.sounds().cue(owner, section, "sounds.cues." + key, fallback);
    }
}
