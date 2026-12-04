package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.check.CheckCategory;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.check.FloodType;
import com.mcserver.mcguard.client.Signatures;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.network.BanStore;
import com.mcserver.mcguard.network.Firewall;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/** An argument kind: its name in usage strings and where tab completion takes values from. */
public final class Arg {

    public interface Source {
        Collection<String> values(McGuardPlugin plugin, CommandSender sender);
    }

    /** A source that also sees the arguments typed before the one being completed. */
    public interface ContextSource {
        Collection<String> values(McGuardPlugin plugin, CommandSender sender, String[] typed);
    }

    public final String name;
    private final ContextSource source;

    private Arg(String name, ContextSource source) {
        this.name = name;
        this.source = source;
    }

    public Collection<String> values(McGuardPlugin plugin, CommandSender sender, String[] typed) {
        try {
            Collection<String> v = source.values(plugin, sender, typed);
            return v == null ? Collections.emptyList() : v;
        } catch (RuntimeException e) {
            return Collections.emptyList();
        }
    }

    public static Arg of(String name, String... choices) {
        List<String> list = Collections.unmodifiableList(Arrays.asList(choices));
        return new Arg(name, (p, s, t) -> list);
    }

    public static Arg dynamic(String name, Source source) {
        return new Arg(name, (p, s, t) -> source.values(p, s));
    }

    public static Arg contextual(String name, ContextSource source) {
        return new Arg(name, source);
    }

    // ------------------------------------------------------------------ common kinds

    /** Typo-tolerant booleans are accepted; only the canonical ones are suggested. */
    public static final Arg BOOL = of("true|false", "true", "false");
    public static final Arg BOOL_DEFAULT = of("true|false|default", "true", "false", "default");
    public static final Arg TOGGLE = of("on|off", "on", "off");
    public static final Arg TEXT = of("text");
    public static final Arg NUMBER = of("number");
    public static final Arg DURATION = of("duration", "30s", "5m", "1h", "12h", "1d", "7d", "30d", "perm");
    public static final Arg MODE = of("mode", "observe", "balanced", "strict", "paranoid");
    public static final Arg SENSITIVITY = of("level", "low", "normal", "high", "extreme");
    public static final Arg PUNISH = of("action", "none", "kick", "ban", "tempban:7d", "command:");
    public static final Arg PAGE = of("page", "1", "2", "3");
    public static final Arg TARGET = dynamic("target", (p, s) -> {
        List<String> out = new ArrayList<>(Settings.TARGETS);
        out.add("op");
        out.add("flight");
        return out;
    });
    public static final Arg PLAYER = dynamic("player", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (Player pl : Bukkit.getOnlinePlayers()) out.add(pl.getName());
        return out;
    });
    public static final Arg OFFLINE = dynamic("player", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (Player pl : Bukkit.getOnlinePlayers()) out.add(pl.getName());
        if (p.records() != null) {
            for (String n : p.records().knownNames()) {
                if (out.size() > 200) break;
                if (!out.contains(n)) out.add(n);
            }
        }
        return out;
    });
    public static final Arg CHECK = dynamic("check", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (CheckType t : CheckType.values()) out.add(t.id);
        return out;
    });
    public static final Arg CHECK_ALL = dynamic("check|all", (p, s) -> {
        List<String> out = new ArrayList<>();
        out.add("all");
        for (CheckType t : CheckType.values()) out.add(t.id);
        return out;
    });
    public static final Arg CATEGORY = dynamic("category", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (CheckCategory c : CheckCategory.values()) out.add(c.id());
        return out;
    });
    public static final Arg FLOOD = dynamic("type", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (FloodType f : FloodType.values()) out.add(f.id());
        return out;
    });
    public static final Arg WORLD = dynamic("world", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) out.add(w.getName());
        return out;
    });
    public static final Arg SIGNATURE = dynamic("signature", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (Signatures.Signature sig : p.signatures().all()) out.add(sig.id);
        return out;
    });
    public static final Arg SIG_ACTION = of("action", "allow", "info", "watch", "flag", "kick", "ban");
    public static final Arg PATH = dynamic("path", (p, s) -> p.configs().leafPaths());
    public static final Arg SECTION = dynamic("section", (p, s) -> p.configs().children(""));
    public static final Arg PROFILE = dynamic("profile", (p, s) -> p.configs().profiles());
    public static final Arg BACKUP = dynamic("backup", (p, s) -> p.configs().backups());
    public static final Arg BANNED = dynamic("player|ip", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (BanStore.Ban b : p.bans().list()) out.add(b.target());
        return out;
    });
    public static final Arg FIREWALL = dynamic("ip|cidr", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (Firewall.Rule r : p.firewall().list()) out.add(r.range.text());
        return out;
    });
    public static final Arg IP = dynamic("ip|cidr", (p, s) -> {
        List<String> out = new ArrayList<>();
        for (PlayerData d : p.players().all()) {
            if (d.ip != null && !d.ip.equals("?")) out.add(d.ip);
        }
        return out;
    });
}
