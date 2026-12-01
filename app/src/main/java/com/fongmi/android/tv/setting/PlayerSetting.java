package com.fongmi.android.tv.setting;

import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;

import com.fongmi.android.tv.App;
import com.github.catvod.utils.Prefers;

import java.util.concurrent.TimeUnit;

public class PlayerSetting {

    public static final int EXO = 0;
    public static final int IJK = 1;
    public static final int MPV = 2;
    public static final int RENDER_SURFACE = 0;
    public static final int RENDER_TEXTURE = 1;
    public static final int MPV_RENDER_OPENGL = 0;
    public static final int MPV_RENDER_VULKAN = 1;
    public static final int AUDIO_BACKGROUND_ARTWORK = 0;
    public static final int AUDIO_BACKGROUND_DARK_NEON = 1;
    public static final int AUDIO_BACKGROUND_BLACK_GOLD = 2;
    public static final int AUDIO_BACKGROUND_SUNSET = 3;
    public static final int AUDIO_BACKGROUND_MINT = 4;
    public static final int AUDIO_BACKGROUND_CANDY = 5;
    public static final int AUDIO_BACKGROUND_SKY = 6;
    public static final int AUDIO_BACKGROUND_ROSE = 7;
    public static final int AUDIO_BACKGROUND_CYBER = 8;
    public static final int AUDIO_BACKGROUND_FOREST = 9;
    public static final int AUDIO_BACKGROUND_LEMON = 10;
    public static final int AUDIO_BACKGROUND_DUSK = 11;
    public static final int AUDIO_BACKGROUND_RANDOM = 12;
    public static final int PAD_LIVE_FULLSCREEN = 0;
    public static final int PAD_LIVE_STANDARD = 1;
    private static final int DEFAULT_PLAY_CACHE_OPTION = 0;

    public static int getPlayer() {
        int player = Prefers.getInt("player", EXO);
        if (isPlayer(player)) return player;
        putPlayer(EXO);
        return EXO;
    }

    public static void putPlayer(int player) {
        Prefers.put("player", sanitizePlayer(player));
    }

    public static boolean isImmersiveAudioMode() {
        return Prefers.getBoolean("immersive_audio_mode", false);
    }

    public static void putImmersiveAudioMode(boolean enabled) {
        Prefers.put("immersive_audio_mode", enabled);
    }

    public static int getAudioBackground() {
        return Math.min(Math.max(Prefers.getInt("audio_background", AUDIO_BACKGROUND_ARTWORK), AUDIO_BACKGROUND_ARTWORK), AUDIO_BACKGROUND_RANDOM);
    }

    public static void putAudioBackground(int background) {
        Prefers.put("audio_background", Math.min(Math.max(background, AUDIO_BACKGROUND_ARTWORK), AUDIO_BACKGROUND_RANDOM));
    }

    public static int getAudioBackgroundSeed() {
        return Prefers.getInt("audio_background_seed", 0x5A17B3);
    }

    public static void putAudioBackgroundSeed(int seed) {
        Prefers.put("audio_background_seed", seed);
    }

    public static int getAudioBackgroundDecorationSeed() {
        return Prefers.getInt("audio_background_decoration_seed", getAudioBackgroundSeed());
    }

    public static void putAudioBackgroundDecorationSeed(int seed) {
        Prefers.put("audio_background_decoration_seed", seed);
    }

    public static boolean isAudioBackgroundDecorated() {
        return Prefers.getBoolean("audio_background_decorated", true);
    }

    public static void putAudioBackgroundDecorated(boolean decorated) {
        Prefers.put("audio_background_decorated", decorated);
    }

    public static boolean isAudioBackgroundLightEffect() {
        return Prefers.getBoolean("audio_background_light_effect", false);
    }

    public static void putAudioBackgroundLightEffect(boolean enabled) {
        Prefers.put("audio_background_light_effect", enabled);
    }

    public static boolean isPlayer(int player) {
        return player == EXO || player == IJK || player == MPV;
    }

    public static int sanitizePlayer(int player) {
        return player == IJK || player == MPV ? player : EXO;
    }

    public static int nextPlayer(int player) {
        return switch (sanitizePlayer(player)) {
            case EXO -> IJK;
            case IJK -> MPV;
            default -> EXO;
        };
    }

    public static int getRender() {
        return Math.min(Math.max(Prefers.getInt("render", RENDER_SURFACE), RENDER_SURFACE), RENDER_TEXTURE);
    }

    public static void putRender(int render) {
        int value = Math.min(Math.max(render, RENDER_SURFACE), RENDER_TEXTURE);
        Prefers.put("render", value);
        if (isTunnel() && value == RENDER_TEXTURE) Prefers.put("tunnel", false);
        if (isExoEnhanced() && value == RENDER_TEXTURE) Prefers.put("exo_4k_compat", false);
    }

    public static int getMpvRender() {
        int render = Prefers.getInt("mpv_render", MPV_RENDER_OPENGL);
        return render == MPV_RENDER_VULKAN ? MPV_RENDER_VULKAN : MPV_RENDER_OPENGL;
    }

    public static void putMpvRender(int render) {
        Prefers.put("mpv_render", render == MPV_RENDER_VULKAN ? MPV_RENDER_VULKAN : MPV_RENDER_OPENGL);
    }

    public static int getPadLiveMode() {
        return Prefers.getInt("pad_live_mode", PAD_LIVE_FULLSCREEN) == PAD_LIVE_STANDARD ? PAD_LIVE_STANDARD : PAD_LIVE_FULLSCREEN;
    }

    public static void putPadLiveMode(int mode) {
        Prefers.put("pad_live_mode", mode == PAD_LIVE_STANDARD ? PAD_LIVE_STANDARD : PAD_LIVE_FULLSCREEN);
    }

    public static boolean isPadLiveFullscreen() {
        return getPadLiveMode() == PAD_LIVE_FULLSCREEN;
    }

    public static int getSize() {
        return Prefers.getInt("size", 2);
    }

    public static void putSize(int size) {
        Prefers.put("size", size);
    }

    public static int getScale() {
        return Prefers.getInt("scale");
    }

    public static void putScale(int scale) {
        Prefers.put("scale", scale);
    }

    public static int getEpisodeColumn() {
        return Math.min(Math.max(Prefers.getInt("episode_column", 2), 1), 2);
    }

    public static void putEpisodeColumn(int column) {
        Prefers.put("episode_column", column == 1 ? 1 : 2);
    }

    public static int getBuffer() {
        return getBuffer(getPlayer());
    }

    public static int getBuffer(int kernel) {
        return KernelPerformanceSetting.getBuffer(sanitizePlayer(kernel));
    }

    public static void putBuffer(int buffer) {
        KernelPerformanceSetting.putBuffer(getPlayer(), buffer);
    }

    public static int getBufferBytesOption() {
        return KernelPerformanceSetting.getBufferBytesOption(getPlayer());
    }

    public static void putBufferBytesOption(int option) {
        KernelPerformanceSetting.putBufferBytesOption(getPlayer(), option);
    }

    public static int getBufferBytes() {
        return getBufferBytes(getPlayer());
    }

    public static int getBufferBytes(int kernel) {
        return switch (KernelPerformanceSetting.getBufferBytesOption(sanitizePlayer(kernel))) {
            case 1 -> 64 * 1024 * 1024;
            case 2 -> 128 * 1024 * 1024;
            case 3 -> 256 * 1024 * 1024;
            default -> 0;
        };
    }

    public static int getBackBufferOption() {
        return getBackBufferOption(getPlayer());
    }

    public static int getBackBufferOption(int kernel) {
        return KernelPerformanceSetting.getBackBufferOption(sanitizePlayer(kernel));
    }

    public static void putBackBufferOption(int option) {
        KernelPerformanceSetting.putBackBufferOption(getPlayer(), option);
    }

    public static int getBackBufferMs() {
        return getBackBufferMs(getPlayer());
    }

    public static int getBackBufferMs(int kernel) {
        return switch (KernelPerformanceSetting.getBackBufferOption(sanitizePlayer(kernel))) {
            case 1 -> 15_000;
            case 2 -> 30_000;
            case 3 -> 60_000;
            default -> 0;
        };
    }

    public static int getPlayCacheOption() {
        return KernelPerformanceSetting.getPlayCacheOption(getPlayer());
    }

    public static void putPlayCacheOption(int option) {
        KernelPerformanceSetting.putPlayCacheOption(getPlayer(), option);
    }

    public static long getPlayCacheSize() {
        return getPlayCacheSize(getPlayer());
    }

    public static long getPlayCacheSize(int kernel) {
        return switch (KernelPerformanceSetting.getPlayCacheOption(sanitizePlayer(kernel))) {
            case 1 -> 256L * 1024 * 1024;
            case 2 -> 512L * 1024 * 1024;
            case 3 -> 1024L * 1024 * 1024;
            case 4 -> 2L * 1024 * 1024 * 1024;
            default -> 128L * 1024 * 1024;
        };
    }

    public static boolean isAutoChange() {
        return Prefers.getBoolean("player_auto_change", true);
    }

    public static void putAutoChange(boolean autoChange) {
        Prefers.put("player_auto_change", autoChange);
    }

    /**
     * T2-24：容灾看门狗在换线路前，允许对同一线路重试的轮数。
     *
     * <p>0 = 线路判定为坏即直接换源（不原地重试）；默认 1，最多 3，防止无限重试卡在看门狗里。
     */
    public static int getFailoverRounds() {
        int rounds = Prefers.getInt("player_failover_rounds", 1);
        if (rounds < 0) return 0;
        return Math.min(rounds, 3);
    }

    public static void putFailoverRounds(int rounds) {
        Prefers.put("player_failover_rounds", Math.max(0, Math.min(rounds, 3)));
    }

    public static boolean isAutoPlay() {
        return Prefers.getBoolean("player_auto_play", true);
    }

    public static void putAutoPlay(boolean autoPlay) {
        Prefers.put("player_auto_play", autoPlay);
    }

    /** Whether MPV should enter the HDMV Blu-ray menu instead of the main title. */
    public static boolean isBlurayMenu() {
        return Prefers.getBoolean("playback_bluray_menu", false);
    }

    public static void putBlurayMenu(boolean enabled) {
        Prefers.put("playback_bluray_menu", enabled);
    }

    public static int getBackground() {
        int stored = Prefers.getInt("background", BackgroundPlaybackPolicy.ON);
        int normalized = BackgroundPlaybackPolicy.normalize(stored);
        if (stored != normalized) Prefers.put("background", normalized);
        return normalized;
    }

    public static void putBackground(int background) {
        Prefers.put("background", BackgroundPlaybackPolicy.normalize(background));
    }

    /**
     * 底部控制条背景透明度，0..100。
     * TV 旧行为为全不透明(100)，手机旧行为为 20。
     */
    public static int getControlAlpha() {
        int fallback = com.fongmi.android.tv.utils.Util.isLeanback() ? 100 : 20;
        return Math.min(Math.max(Prefers.getInt("control_alpha", fallback), 0), 100);
    }

    public static void putControlAlpha(int value) {
        Prefers.put("control_alpha", Math.min(Math.max(value, 0), 100));
    }

    /** 0..100 -> 0..255 */
    public static int getControlAlphaValue() {
        return getControlAlpha() * 255 / 100;
    }

    /** 把当前透明度应用到播放页控制条根 view：TV 保留 28dp 上圆角，手机纯黑。 */
    public static void applyControlAlpha(View view) {
        if (view == null) return;
        int alpha = getControlAlphaValue();
        if (com.fongmi.android.tv.utils.Util.isLeanback()) {
            GradientDrawable drawable = new GradientDrawable();
            // 高字节用 alpha、低字节只取 RGB；不能 OR 0xFF1F1F1F，否则透明度恒失效。
            drawable.setColor((alpha << 24) | 0x001F1F1F);
            float radius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 28,
                    App.get().getResources().getDisplayMetrics());
            drawable.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
            view.setBackground(drawable);
        } else {
            view.setBackground(new ColorDrawable(Color.argb(alpha, 0, 0, 0)));
        }
    }

    /** 把当前透明度应用到播放页顶部标题栏：与底部控制条对称，保留 28dp 下圆角。 */
    public static void applyControlAlphaTop(View view) {
        if (view == null) return;
        int alpha = getControlAlphaValue();
        if (com.fongmi.android.tv.utils.Util.isLeanback()) {
            GradientDrawable drawable = new GradientDrawable();
            drawable.setColor((alpha << 24) | 0x001F1F1F);
            float radius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 28,
                    App.get().getResources().getDisplayMetrics());
            // 底部是上圆角，顶部取镜像的下圆角，两块黑底对着画面中间。
            drawable.setCornerRadii(new float[]{0, 0, 0, 0, radius, radius, radius, radius});
            view.setBackground(drawable);
        } else {
            view.setBackground(new ColorDrawable(Color.argb(alpha, 0, 0, 0)));
        }
    }

    public static boolean isBackgroundOff() {
        return !isBackgroundOn();
    }

    public static boolean isBackgroundOn() {
        return BackgroundPlaybackPolicy.isEnabled(getBackground());
    }

    public static float getSpeed() {
        return Math.min(Math.max(Prefers.getFloat("speed", 3), 2), 5);
    }

    public static void putSpeed(float speed) {
        Prefers.put("speed", speed);
    }

    public static float getDefaultSpeed() {
        return Math.min(Math.max(Prefers.getFloat("play_speed", 1), 0.5f), 5);
    }

    public static void putDefaultSpeed(float speed) {
        Prefers.put("play_speed", Math.min(Math.max(speed, 0.5f), 5));
    }

    public static float getBrightness() {
        return Math.min(Math.max(Prefers.getFloat("player_brightness", -1), -1), 1);
    }

    public static void putBrightness(float brightness) {
        Prefers.put("player_brightness", Math.min(Math.max(brightness, 0), 1));
    }

    public static boolean isCaption() {
        return Prefers.getBoolean("caption");
    }

    public static void putCaption(boolean caption) {
        Prefers.put("caption", caption);
    }

    public static boolean hasCaption() {
        return new Intent(Settings.ACTION_CAPTIONING_SETTINGS).resolveActivity(App.get().getPackageManager()) != null;
    }

    public static boolean isTunnel() {
        return Prefers.getBoolean("tunnel");
    }

    public static void putTunnel(boolean tunnel) {
        Prefers.put("tunnel", tunnel);
        if (tunnel) Prefers.put("render", RENDER_SURFACE);
    }

    public static boolean isTunnelingEnabled() {
        return isTunnel() && getRender() == RENDER_SURFACE;
    }

    public static boolean isExo4KCompat() {
        return isExoEnhanced();
    }

    public static boolean isExoEnhanced() {
        return Prefers.getBoolean("exo_4k_compat");
    }

    public static void putExo4KCompat(boolean value) {
        putExoEnhanced(value);
    }

    public static void putExoEnhanced(boolean value) {
        Prefers.put("exo_4k_compat", value);
        if (value) Prefers.put("render", RENDER_SURFACE);
    }

    public static boolean isAudioPrefer() {
        return isAudioPrefer(getPlayer());
    }

    public static boolean isAudioPrefer(int kernel) {
        return KernelPerformanceSetting.isAudioPrefer(sanitizePlayer(kernel));
    }

    public static void putAudioPrefer(boolean audioPrefer) {
        KernelPerformanceSetting.putAudioPrefer(getPlayer(), audioPrefer);
    }

    public static boolean isAudioPassThrough() {
        return isAudioPassThrough(getPlayer());
    }

    public static boolean isAudioPassThrough(int kernel) {
        return KernelPerformanceSetting.isAudioPassThrough(sanitizePlayer(kernel));
    }

    public static void putAudioPassThrough(boolean audioPassThrough) {
        KernelPerformanceSetting.putAudioPassThrough(getPlayer(), audioPassThrough);
    }

    public static boolean isVideoPrefer() {
        return isVideoPrefer(getPlayer());
    }

    public static boolean isVideoPrefer(int kernel) {
        return KernelPerformanceSetting.isVideoPrefer(sanitizePlayer(kernel));
    }

    public static void putVideoPrefer(boolean videoPrefer) {
        KernelPerformanceSetting.putVideoPrefer(getPlayer(), videoPrefer);
    }

    public static boolean isPreferAAC() {
        return isPreferAAC(getPlayer());
    }

    public static boolean isPreferAAC(int kernel) {
        return KernelPerformanceSetting.isPreferAac(sanitizePlayer(kernel));
    }

    public static void putPreferAAC(boolean preferAAC) {
        KernelPerformanceSetting.putPreferAac(getPlayer(), preferAAC);
    }

    public static float getSubtitleTextSize() {
        return Prefers.getFloat("subtitle_text_size");
    }

    public static void putSubtitleTextSize(float value) {
        Prefers.put("subtitle_text_size", value);
    }

    public static float getSubtitlePosition() {
        return Prefers.getFloat("subtitle_position");
    }

    public static void putSubtitlePosition(float value) {
        Prefers.put("subtitle_position", value);
    }

    public static boolean isDesktopLyrics() {
        return isImmersiveAudioMode() && Prefers.getBoolean("desktop_lyrics");
    }

    public static void putDesktopLyrics(boolean value) {
        Prefers.put("desktop_lyrics", value);
    }

    public static int getDesktopLyricsX(int defaultValue) {
        return Prefers.getInt("desktop_lyrics_x", defaultValue);
    }

    public static int getDesktopLyricsY(int defaultValue) {
        return Prefers.getInt("desktop_lyrics_y", defaultValue);
    }

    public static void putDesktopLyricsPosition(int x, int y) {
        Prefers.put("desktop_lyrics_x", x);
        Prefers.put("desktop_lyrics_y", y);
    }

    public static void resetDesktopLyricsPosition() {
        Prefers.remove("desktop_lyrics_x");
        Prefers.remove("desktop_lyrics_y");
    }

    public static long getLyricsTimeOffsetMs() {
        return Math.min(Math.max(Prefers.getLong("lyrics_time_offset", 0L), -5000L), 5000L);
    }

    public static void putLyricsTimeOffsetMs(long value) {
        Prefers.put("lyrics_time_offset", Math.min(Math.max(value, -5000L), 5000L));
    }

    public static int getLyricsRows() {
        return Math.min(Math.max(Prefers.getInt("lyrics_rows", 5), 1), 5);
    }

    public static void putLyricsRows(int value) {
        Prefers.put("lyrics_rows", Math.min(Math.max(value, 1), 5));
    }

    public static int getLyricsTextSizeOption() {
        return Math.min(Math.max(Prefers.getInt("lyrics_text_size", 1), 0), 3);
    }

    public static void putLyricsTextSizeOption(int value) {
        Prefers.put("lyrics_text_size", Math.min(Math.max(value, 0), 3));
    }

    public static float getLyricsTextSizeScale() {
        return switch (getLyricsTextSizeOption()) {
            case 0 -> 0.85f;
            case 2 -> 1.15f;
            case 3 -> 1.3f;
            default -> 1f;
        };
    }

    public static boolean isKaraokeMode() {
        return isImmersiveAudioMode() && Prefers.getBoolean("karaoke_mode");
    }

    public static void putKaraokeMode(boolean value) {
        Prefers.put("karaoke_mode", value);
    }

    public static int getKaraokeDifficulty() {
        return Math.min(Math.max(Prefers.getInt("karaoke_difficulty", 0), 0), 2);
    }

    public static void putKaraokeDifficulty(int value) {
        Prefers.put("karaoke_difficulty", Math.min(Math.max(value, 0), 2));
    }

    public static double getKaraokeToleranceSemitones() {
        return switch (getKaraokeDifficulty()) {
            case 1 -> 1.5;
            case 2 -> 1.0;
            default -> 2.0;
        };
    }

    public static long getKaraokeMicDelayMs() {
        return Math.min(Math.max(Prefers.getLong("karaoke_mic_delay", 0L), -1000L), 1000L);
    }

    public static void putKaraokeMicDelayMs(long value) {
        Prefers.put("karaoke_mic_delay", Math.min(Math.max(value, -1000L), 1000L));
    }

    public static boolean isKaraokeBasicPitchTflite() {
        return Prefers.getBoolean("karaoke_basic_pitch_tflite");
    }

    public static void putKaraokeBasicPitchTflite(boolean value) {
        Prefers.put("karaoke_basic_pitch_tflite", value);
    }

    public static String getKaraokeGithubSources() {
        return Prefers.getString("karaoke_github_sources");
    }

    public static void putKaraokeGithubSources(String value) {
        Prefers.put("karaoke_github_sources", value == null ? "" : value.trim());
    }

    public static boolean isOsdTitle() {
        return Prefers.getBoolean("player_osd_title");
    }

    public static void putOsdTitle(boolean value) {
        Prefers.put("player_osd_title", value);
    }

    public static boolean isOsdResolution() {
        String key = "player_osd_resolution";
        return Prefers.getPrefers().contains(key) ? Prefers.getBoolean(key) : isOsdTitle();
    }

    public static void putOsdResolution(boolean value) {
        Prefers.put("player_osd_resolution", value);
    }

    public static boolean isOsdTime() {
        return Prefers.getBoolean("player_osd_time");
    }

    public static void putOsdTime(boolean value) {
        Prefers.put("player_osd_time", value);
    }

    public static boolean isOsdProgress() {
        return Prefers.getBoolean("player_osd_progress");
    }

    public static void putOsdProgress(boolean value) {
        Prefers.put("player_osd_progress", value);
    }

    public static boolean isOsdTraffic() {
        return Prefers.getBoolean("player_osd_traffic");
    }

    public static void putOsdTraffic(boolean value) {
        Prefers.put("player_osd_traffic", value);
    }

    public static boolean isOsdMini() {
        return Prefers.getBoolean("player_osd_mini");
    }

    public static void putOsdMini(boolean value) {
        Prefers.put("player_osd_mini", value);
    }

    public static boolean isOsdDiagnostics() {
        return Prefers.getBoolean("player_osd_diagnostics");
    }

    public static void putOsdDiagnostics(boolean value) {
        Prefers.put("player_osd_diagnostics", value);
    }

    public static boolean isOsdEnabled() {
        return isOsdTitle() || isOsdResolution() || isOsdTime() || isOsdProgress() || isOsdTraffic() || isOsdMini() || isOsdDiagnostics();
    }

    /**
     * Seek steps in seconds. Index 1 (10s) is the historical fixed value, so an
     * untouched install keeps exactly the previous behaviour.
     */
    private static final long[] SEEK_STEP_SECONDS = {5L, 10L, 15L, 30L, 60L};

    public static int getSeekStepIndex() {
        return Math.min(Math.max(Prefers.getInt("seek_step", 1), 0), SEEK_STEP_SECONDS.length - 1);
    }

    public static void putSeekStepIndex(int index) {
        Prefers.put("seek_step", Math.min(Math.max(index, 0), SEEK_STEP_SECONDS.length - 1));
    }

    /**
     * The seek increment applied per D-pad left/right repeat while holding, in
     * milliseconds. The media fast-forward/rewind keys keep their own media3
     * increments and are deliberately not affected.
     */
    public static long getSeekStepMs() {
        return TimeUnit.SECONDS.toMillis(SEEK_STEP_SECONDS[getSeekStepIndex()]);
    }
}
