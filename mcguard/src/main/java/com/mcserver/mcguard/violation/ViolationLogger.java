package com.mcserver.mcguard.violation;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.data.FlagEntry;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.Text;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Append-only log files under plugins/McGuard/logs, written on the IO thread. */
public final class ViolationLogger {

    private final McGuardPlugin plugin;
    private final File dir;

    public ViolationLogger(McGuardPlugin plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "logs");
    }

    private static String day(long time) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date(time));
    }

    public void flag(String player, FlagEntry e) {
        if (!plugin.settings().logFile) return;
        String line = Durations.stamp(e.time) + " | " + player + " | " + e.check.id + " | vl=" + Text.f1(e.vl)
                + " | sev=" + Text.f2(e.severity) + " | " + Text.sanitize(e.detail, 200) + " | " + e.world + " "
                + Text.f1(e.x) + " " + Text.f1(e.y) + " " + Text.f1(e.z) + " | ping=" + e.ping + " | tps=" + Text.f1(e.tps);
        append("flags-" + day(e.time) + ".log", line);
    }

    public void punishment(String player, String type, String reason, String by, long duration) {
        String line = Durations.stamp(System.currentTimeMillis()) + " | " + player + " | " + type + " | by " + by
                + (duration > 0 ? " | " + Durations.format(duration) : "") + " | " + Text.sanitize(reason, 300);
        append("punishments.log", line);
    }

    public void attack(String line) {
        append("attacks.log", Durations.stamp(System.currentTimeMillis()) + " | " + line);
    }

    public void write(String file, String content) {
        plugin.io(() -> {
            try {
                dir.mkdirs();
                Files.write(new File(dir, file).toPath(), content.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ex) {
                plugin.getLogger().warning("Could not write " + file + ": " + ex.getMessage());
            }
        });
    }

    private void append(String file, String line) {
        plugin.io(() -> {
            try {
                dir.mkdirs();
                Files.write(new File(dir, file).toPath(), (line + System.lineSeparator()).getBytes(StandardCharsets.UTF_8),
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ex) {
                plugin.getLogger().warning("Could not write " + file + ": " + ex.getMessage());
            }
        });
    }

    public File directory() {
        return dir;
    }
}
