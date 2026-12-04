package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.data.PlayerRecord;
import com.mcserver.mcguard.util.BlockKey;
import com.mcserver.mcguard.util.Text;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** X-ray statistics, fake-ore baits and ESP tracking. */
final class VisionCommands {

    private VisionCommands() { }

    static void register(McGuardCommand cmd, McGuardPlugin plugin) {
        String cat = "vision";

        cmd.add(cat, "vision", "<player>", Sub.Level.VIEW, "X-ray, bait and ESP status of a player at once", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.onTarget(p, () -> {
                c.header("Vision checks for " + p.getName());
                c.kv("X-ray", plugin.xray().summary(d));
                c.kv("Baits", plugin.baits().summary(d));
                c.kv("ESP", plugin.esp().summary(d));
            });
        }, Arg.PLAYER);

        cmd.add(cat, "xray", "<player>", Sub.Level.VIEW, "Live x-ray analysis: hidden veins, beelines, ore ratio", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.onTarget(p, () -> {
                c.header("X-ray analysis of " + p.getName());
                c.kv("Window", plugin.xray().summary(d));
                c.kv("Session ores", d.xray.sessionOres.isEmpty() ? "none" : d.xray.sessionOres.toString());
                c.kv("Session stone", d.xray.sessionStone);
                c.kv("Score buffer", Text.f2(d.xray.buffer));
            });
        }, Arg.PLAYER);

        cmd.add(cat, "xray ores", "<player>", Sub.Level.VIEW, "Log of valuable ores a player mined, with exposure", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            List<String> log = new ArrayList<>(d.xray.oreLog);
            c.header("Ore log of " + p.getName() + " (" + log.size() + ")");
            if (log.isEmpty()) c.line("No valuable ores mined this session.");
            int from = Math.max(0, log.size() - 15);
            for (int i = from; i < log.size(); i++) c.sender.sendMessage(Text.color(" &8- &7") + log.get(i));
        }, Arg.PLAYER);

        cmd.add(cat, "xray top", "[count]", Sub.Level.VIEW, "Online players ranked by hidden-ore ratio this session", c -> {
            int n = c.has(0) ? c.integer(0, 1, 50) : 10;
            Set<Material> tracked = plugin.xray().trackedOres();
            List<Object[]> rows = new ArrayList<>();
            for (PlayerData d : plugin.players().all()) {
                int ores = 0;
                for (Map.Entry<Material, Integer> e : new LinkedHashMap<>(d.xray.sessionOres).entrySet()) {
                    if (tracked.contains(e.getKey())) ores += e.getValue();
                }
                int stone = d.xray.sessionStone;
                if (ores == 0) continue;
                rows.add(new Object[]{d.name, ores, stone, (double) ores / (ores + stone)});
            }
            rows.sort((a, b) -> Double.compare((double) b[3], (double) a[3]));
            c.header("Ore ratio ranking");
            if (rows.isEmpty()) c.line("Nobody mined tracked ores this session.");
            for (int i = 0; i < Math.min(n, rows.size()); i++) {
                Object[] r = rows.get(i);
                c.line("&f" + r[0] + " &7ores &f" + r[1] + " &7stone &f" + r[2] + " &7ratio &c" + Text.pct((double) r[3]));
            }
        }, Arg.of("count", "5", "10", "20"));

        cmd.add(cat, "xray history", "<player>", Sub.Level.VIEW, "Lifetime ores and stone from the player's record", c -> {
            String name = c.req(0, "player");
            c.async(() -> {
                PlayerRecord r = PlayerCommands.find(plugin, name);
                c.header("Lifetime mining of " + r.name);
                synchronized (r) {
                    c.kv("Stone-like blocks", r.stone);
                    if (r.ores.isEmpty()) c.line("No valuable ores recorded.");
                    int total = 0;
                    for (Map.Entry<String, Integer> e : r.ores.entrySet()) {
                        c.line("&f" + e.getKey() + " &7" + e.getValue());
                        total += e.getValue();
                    }
                    if (total > 0) c.kv("Ore ratio", Text.pct((double) total / Math.max(1, total + r.stone)));
                }
            });
        }, Arg.OFFLINE);

        cmd.add(cat, "xray tracked", "", Sub.Level.VIEW, "Ores the x-ray analysis tracks", c -> {
            List<String> names = new ArrayList<>();
            for (Material m : plugin.xray().trackedOres()) names.add(m.name().toLowerCase(java.util.Locale.ROOT));
            c.kv("Tracked ores", String.join(", ", names));
            c.raw("&7Change with &f/mcguard check set xray ores <comma list>");
        });

        cmd.add(cat, "xray reset", "<player>", Sub.Level.ADMIN, "Clears a player's x-ray window and score", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.onTarget(p, () -> {
                plugin.xray().reset(d);
                plugin.xray().clearWindow(d);
                d.xray.buffer = 0.0;
                c.ok("X-ray data of " + p.getName() + " cleared.");
            });
        }, Arg.PLAYER);

        cmd.add(cat, "bait", "<player> [count]", Sub.Level.ADMIN, "Places fake ores near a mining player now (only x-ray can see them)", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            int count = c.has(1) ? c.integer(1, 1, 16) : 3;
            c.onTarget(p, () -> {
                int placed = plugin.baits().place(p, d, count, System.currentTimeMillis());
                if (placed == 0) {
                    c.fail("No safe spot for a bait near " + p.getName() + " (needs to be underground, sealed in stone and out of sight).");
                } else {
                    c.ok("Placed " + placed + " bait(s) around " + p.getName() + ".");
                }
            });
        }, Arg.PLAYER, Arg.of("count", "1", "3", "5"));

        cmd.add(cat, "bait clear", "<player>", Sub.Level.ADMIN, "Removes a player's baits (restores the real blocks for them)", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.onTarget(p, () -> c.ok("Removed " + plugin.baits().clear(p, d) + " bait(s) of " + p.getName() + "."));
        }, Arg.PLAYER);

        cmd.add(cat, "bait list", "<player>", Sub.Level.VIEW, "Active baits around a player", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            List<PlayerData.Bait> list = new ArrayList<>(d.xray.baits.values());
            c.header("Baits of " + p.getName() + " (" + list.size() + ")");
            if (list.isEmpty()) c.line("None active.");
            long now = System.currentTimeMillis();
            for (PlayerData.Bait b : list) {
                c.line("&f" + b.shown.name().toLowerCase(java.util.Locale.ROOT) + " &7at &f" + BlockKey.x(b.key) + " "
                        + BlockKey.y(b.key) + " " + BlockKey.z(b.key) + " &7in " + b.world + " &8(expires in "
                        + Math.max(0L, (b.expiresAt - now) / 1000L) + "s" + (b.seenTurn ? ", &cdug toward" : "") + "&8)");
            }
        }, Arg.PLAYER);

        cmd.add(cat, "bait info", "<player>", Sub.Level.VIEW, "Bait score of a player", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.onTarget(p, () -> c.kv(p.getName(), plugin.baits().summary(d)));
        }, Arg.PLAYER);

        cmd.add(cat, "esp", "<player>", Sub.Level.VIEW, "Live ESP analysis: tracking of hidden players, pre-aims", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.onTarget(p, () -> {
                c.header("ESP analysis of " + p.getName());
                c.kv("Summary", plugin.esp().summary(d));
                c.kv("Pairs tracked", d.esp.pairs.size());
            });
        }, Arg.PLAYER);

        cmd.add(cat, "esp reset", "<player>", Sub.Level.ADMIN, "Clears a player's ESP state", c -> {
            Player p = c.player(0);
            PlayerData d = c.data(p);
            c.onTarget(p, () -> {
                plugin.esp().reset(d);
                d.esp.buffer = 0.0;
                c.ok("ESP data of " + p.getName() + " cleared.");
            });
        }, Arg.PLAYER);
    }
}
