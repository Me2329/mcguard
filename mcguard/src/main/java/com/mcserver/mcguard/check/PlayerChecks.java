package com.mcserver.mcguard.check;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.config.CheckConfig;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.data.PlayerData;
import com.mcserver.mcguard.platform.Compat;
import com.mcserver.mcguard.util.Durations;
import com.mcserver.mcguard.util.Msg;
import com.mcserver.mcguard.util.Stats;
import com.mcserver.mcguard.util.Text;
import com.mcserver.mcguard.violation.AlertService;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Player-state checks that are not movement or combat: inventory use while
 * moving (InventoryMove, ChestStealer), impossible client states
 * (BadPackets), chat and command spam, oversized books/signs/items
 * (Exploit), and the freeze/mute tools staff use while investigating.
 */
public final class PlayerChecks {

    private final McGuardPlugin plugin;

    public PlayerChecks(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    private boolean active(Player p, PlayerData d, CheckType t) {
        return plugin.violations().active(p, d, t);
    }

    private boolean flag(Player p, PlayerData d, CheckType t, double severity, String detail) {
        return plugin.violations().flag(p, d, t, severity, detail);
    }

    private static double sens(Settings s, CheckType t, PlayerData d) {
        double v = s.sens(t);
        return d.bedrock && s.bedrockLenient ? v * 1.6 : v;
    }

    private static boolean recent(long now, long stamp, long window) {
        return stamp > 0L && now - stamp < window;
    }

    private static boolean survival(Player p) {
        GameMode gm = p.getGameMode();
        return gm == GameMode.SURVIVAL || gm == GameMode.ADVENTURE;
    }

    /** Anything that legitimately moves a player without input. */
    private static boolean pushed(Player p, PlayerData d, long now, long since) {
        PlayerData.Movement m = d.move;
        if (d.lastVelocity >= since - 500L || d.lastTeleport >= since || d.lastExplosion >= since - 500L) return true;
        if (recent(now, m.lastIce, 1500L) || recent(now, m.lastLiquid, 1500L) || recent(now, m.lastBubble, 1500L)) return true;
        if (recent(now, m.lastSlime, 1500L) || recent(now, m.lastClimb, 1000L) || recent(now, d.lastVehicle, 1500L)) return true;
        if (p.isInsideVehicle() || p.isFlying() || p.isGliding() || p.isSwimming()) return true;
        try {
            for (Entity e : p.getNearbyEntities(0.9, 1.0, 0.9)) {
                if (e instanceof org.bukkit.entity.LivingEntity || e instanceof org.bukkit.entity.Vehicle) return true;
            }
        } catch (Throwable ignored) {
            return true;
        }
        return false;
    }

    // ================================================================== movement hook

    /**
     * Called by MovementChecks for every move/rotation event before its own checks.
     *
     * @return true when the player should be set back
     */
    public boolean onMove(Player p, PlayerData d, Location from, Location to, double h, long now) {
        Settings s = plugin.settings();
        boolean setback = false;

        // ---- rotations a vanilla client can never send
        float pitch = to.getPitch();
        if (!Float.isFinite(pitch) || !Float.isFinite(to.getYaw()) || Math.abs(pitch) > 90.01F) {
            if (active(p, d, CheckType.BADPACKETS)) {
                if (flag(p, d, CheckType.BADPACKETS, 2.0, "impossible rotation (pitch " + Text.f1(pitch) + ")")) setback = true;
            }
        }

        if (!d.bedrock) {
            if (badSprint(p, d, s, from, to, h, now)) setback = true;
            if (inventoryMove(p, d, s, to, h, now)) setback = true;
        }
        return setback;
    }

    private boolean badSprint(Player p, PlayerData d, Settings s, Location from, Location to, double h, long now) {
        PlayerData.Movement m = d.move;
        boolean sprinting;
        try {
            sprinting = p.isSprinting();
        } catch (Throwable t) {
            return false;
        }
        if (!sprinting || !survival(p) || p.getAllowFlight() || p.isInsideVehicle() || !active(p, d, CheckType.BADPACKETS)) {
            m.lowFoodSince = 0L;
            m.omniBuffer = Math.max(0.0, m.omniBuffer - 0.25);
            return false;
        }
        CheckConfig cc = s.check(CheckType.BADPACKETS);
        boolean setback = false;
        long lag = Math.min(1000L, d.ping());

        // ---- sprinting needs more than 6 food points; the client stops sprinting itself below that
        if (p.getFoodLevel() <= 6) {
            if (m.lowFoodSince == 0L) m.lowFoodSince = now;
            if (now - m.lowFoodSince > cc.millis("low-food-grace-ms", 600L) + lag && h > 0.1) {
                m.lowFoodSince = now;
                if (flag(p, d, CheckType.BADPACKETS, 1.0, "sprinting with " + p.getFoodLevel() + " food")) setback = true;
            }
        } else {
            m.lowFoodSince = 0L;
        }

        // ---- omni-sprint: sprinting sideways or backwards on the ground
        if (h > cc.num("omni-min-speed", 0.2) && p.isOnGround() && !pushed(p, d, now, now - 1000L)) {
            double moveYaw = Math.toDegrees(Math.atan2(-(to.getX() - from.getX()), to.getZ() - from.getZ()));
            double off = Math.min(Stats.yawDiff(moveYaw, to.getYaw()), Stats.yawDiff(moveYaw, from.getYaw()));
            if (off > cc.num("omni-max-angle", 100.0)) {
                m.omniBuffer += 1.0;
                if (m.omniBuffer > cc.num("omni-buffer", 5.0) * sens(s, CheckType.BADPACKETS, d)) {
                    m.omniBuffer = 0.0;
                    if (flag(p, d, CheckType.BADPACKETS, 1.0, "sprinting " + Math.round(off) + " deg away from where they look")) {
                        setback = true;
                    }
                }
            } else {
                m.omniBuffer = Math.max(0.0, m.omniBuffer - 0.25);
            }
        }
        return setback;
    }

    private boolean inventoryMove(Player p, PlayerData d, Settings s, Location to, double h, long now) {
        PlayerData.Inv inv = d.inv;
        if (!inv.containerOpen) return false;
        if (!active(p, d, CheckType.INVENTORYMOVE)) return false;
        CheckConfig cc = s.check(CheckType.INVENTORYMOVE);
        long grace = cc.millis("grace-ms", 300L) + Math.min(1000L, d.ping());
        if (now - inv.openedAt < grace || d.lastTeleport >= inv.openedAt) {
            inv.openYaw = to.getYaw();
            inv.openPitch = to.getPitch();
            inv.drift = 0.0;
            return false;
        }
        boolean setback = false;
        double sens = sens(s, CheckType.INVENTORYMOVE, d);

        // ---- the mouse moves the cursor, not the camera, while a screen is open
        double turned = Math.max(Stats.yawDiff(to.getYaw(), inv.openYaw), Math.abs(to.getPitch() - inv.openPitch));
        if (turned > cc.num("max-rotation", 25.0) && !p.isInsideVehicle()) {
            inv.openYaw = to.getYaw();
            inv.openPitch = to.getPitch();
            inv.moveBuffer += 1.0;
            if (inv.moveBuffer > cc.num("rotation-buffer", 1.0) * sens) {
                inv.moveBuffer = 0.0;
                if (flag(p, d, CheckType.INVENTORYMOVE, 1.0, "turned " + Math.round(turned) + " deg with " + inv.openType + " open")) {
                    setback = true;
                }
            }
        }

        // ---- movement keys do nothing while a screen is open: walking on the ground means a cheat
        if (h > 0.0 && p.isOnGround() && !pushed(p, d, now, inv.openedAt)) {
            inv.drift += h;
            if (inv.drift > cc.num("max-distance", 0.8) * sens) {
                double walked = inv.drift;
                inv.drift = 0.0;
                inv.buffer += 1.0;
                if (inv.buffer > cc.num("buffer", 1.0) * sens) {
                    inv.buffer = 0.0;
                    if (flag(p, d, CheckType.INVENTORYMOVE, 1.0 + walked, "walked " + Text.f2(walked) + " blocks with "
                            + inv.openType + " open")) {
                        setback = true;
                    }
                }
            }
        } else if (h == 0.0) {
            inv.buffer = Math.max(0.0, inv.buffer - 0.05);
        }
        return setback;
    }

    // ================================================================== containers and clicks

    /** InventoryOpenEvent (not cancelled). The player's own inventory never reaches the server. */
    public void onContainerOpen(Player p, Inventory top) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null) return;
        InventoryType type;
        try {
            type = top.getType();
        } catch (Throwable t) {
            type = null;
        }
        if (type != null && (type.name().equals("CRAFTING") || type.name().equals("CREATIVE"))) return;
        PlayerData.Inv inv = d.inv;
        Location l = p.getLocation();
        inv.containerOpen = true;
        inv.openedAt = System.currentTimeMillis();
        inv.openYaw = l.getYaw();
        inv.openPitch = l.getPitch();
        inv.openX = l.getX();
        inv.openZ = l.getZ();
        inv.drift = 0.0;
        inv.firstClickAt = 0L;
        inv.clickCount = 0;
        inv.openType = type == null ? "a container" : "a " + type.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    public void onContainerClose(Player p) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d != null) d.inv.containerOpen = false;
    }

    /** Recent horizontal speed in blocks per tick from the movement history. */
    private static double recentSpeed(PlayerData d, long now) {
        PlayerData.Movement m = d.move;
        int len = m.histX.length;
        int count = Math.min(m.histCount, len);
        if (count < 2) return 0.0;
        int newest = (m.histIdx - 1 + len) % len;
        if (now - m.histT[newest] > 120L) return 0.0;
        for (int i = 2; i <= count; i++) {
            int idx = (m.histIdx - i + len) % len;
            long dt = m.histT[newest] - m.histT[idx];
            if (dt >= 140L) {
                double dx = m.histX[newest] - m.histX[idx];
                double dz = m.histZ[newest] - m.histZ[idx];
                return Math.sqrt(dx * dx + dz * dz) / (dt / 50.0);
            }
        }
        return 0.0;
    }

    /**
     * InventoryClickEvent.
     *
     * @param container true when a container (not just the player's own inventory) is open
     * @return true when the click should be cancelled
     */
    public boolean onInventoryClick(Player p, boolean container) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null) return false;
        Settings s = plugin.settings();
        if (!s.enabled) return false;
        if (d.frozen) return true;
        if (plugin.flood().hit(p, d, FloodType.INVENTORY)) return true;
        long now = System.currentTimeMillis();
        PlayerData.Inv inv = d.inv;
        boolean cancel = false;

        // ---- clicking the inventory while running: the player inventory screen stops all movement input
        if (!container && !d.bedrock && survival(p) && active(p, d, CheckType.INVENTORYMOVE)) {
            CheckConfig cc = s.check(CheckType.INVENTORYMOVE);
            double speed = recentSpeed(d, now);
            if (speed > cc.num("max-click-speed", 0.22) && p.isOnGround() && !pushed(p, d, now, now - 1000L)) {
                inv.clickMoveBuffer += 1.0;
                if (inv.clickMoveBuffer > cc.num("click-buffer", 3.0) * sens(s, CheckType.INVENTORYMOVE, d)) {
                    inv.clickMoveBuffer = 0.0;
                    if (flag(p, d, CheckType.INVENTORYMOVE, 1.0, "used the inventory while moving at "
                            + Text.f2(speed) + " blocks/tick")) {
                        cancel = true;
                    }
                }
            } else {
                inv.clickMoveBuffer = Math.max(0.0, inv.clickMoveBuffer - 0.25);
            }
        }

        // ---- chest stealer: instant first click and robotic click rhythm
        if (container && inv.containerOpen && active(p, d, CheckType.CHESTSTEAL)) {
            CheckConfig cc = s.check(CheckType.CHESTSTEAL);
            double sens = sens(s, CheckType.CHESTSTEAL, d);
            if (inv.firstClickAt == 0L) {
                inv.firstClickAt = now;
                long reaction = now - inv.openedAt - Math.min(1000L, d.ping());
                if (reaction < cc.millis("min-first-click-ms", 50L)) {
                    inv.firstClickBuffer += 1.0;
                    if (inv.firstClickBuffer > cc.num("first-click-buffer", 2.0) * sens) {
                        inv.firstClickBuffer = 0.0;
                        if (flag(p, d, CheckType.CHESTSTEAL, 1.0, "took items " + Math.max(0L, reaction)
                                + " ms after " + inv.openType + " opened")) {
                            cancel = true;
                        }
                    }
                } else {
                    inv.firstClickBuffer = Math.max(0.0, inv.firstClickBuffer - 0.5);
                }
            }
            int len = inv.clickTimes.length;
            inv.clickTimes[inv.clickIdx] = now;
            inv.clickIdx = (inv.clickIdx + 1) % len;
            if (inv.clickCount < len) inv.clickCount++;
            int minClicks = Math.max(5, cc.integer("min-clicks", 8));
            if (inv.clickCount >= minClicks) {
                int n = Math.min(inv.clickCount, 16);
                double[] gaps = new double[n - 1];
                int g = 0;
                long prev = -1L;
                for (int i = n; i >= 1; i--) {
                    long t = inv.clickTimes[(inv.clickIdx - i + len) % len];
                    if (prev >= 0L && t - prev > 0L) gaps[g++] = t - prev;
                    prev = t;
                }
                // same-tick bursts come from inventory mods (item scrollers, mouse tweaks), not from stealers with delays
                if (g >= minClicks - 2) {
                    double[] used = java.util.Arrays.copyOf(gaps, g);
                    double mean = Stats.mean(used);
                    double dev = Stats.stdDev(used);
                    if (mean <= cc.num("max-mean-ms", 200.0) && dev <= cc.num("max-deviation-ms", 4.0) / sens) {
                        inv.buffer += 1.0;
                        inv.clickCount = 0;
                        if (inv.buffer > cc.num("buffer", 1.0) * sens) {
                            inv.buffer = 0.0;
                            if (flag(p, d, CheckType.CHESTSTEAL, 1.0, g + " clicks every " + Math.round(mean) + " ms (+/- "
                                    + Text.f1(dev) + ")")) {
                                cancel = true;
                            }
                        }
                    }
                }
            }
        }
        return cancel;
    }

    // ================================================================== chat and commands

    private static String normalize(String message) {
        String m = Text.strip(message).toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", "");
        return m.length() > 120 ? m.substring(0, 120) : m;
    }

    /**
     * Chat message (may be called asynchronously).
     *
     * @return true when the message should be blocked
     */
    private static String muteMessage(Settings s, PlayerData d, long now) {
        long left = d.mutedUntil - now;
        String time = left > 50L * 365L * 86_400_000L ? "ever" : Durations.format(left);
        return Text.color(s.muteMessage).replace("{time}", time)
                .replace("{reason}", d.muteReason.isEmpty() ? "muted by staff" : Text.sanitize(d.muteReason, 120));
    }

    public boolean onChat(Player p, String message) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null) return false;
        Settings s = plugin.settings();
        long now = System.currentTimeMillis();
        if (d.mutedUntil > now) {
            Msg.raw(p, muteMessage(s, d, now));
            return true;
        }
        if (!s.enabled) return false;
        if (plugin.flood().hit(p, d, FloodType.CHAT)) return true;
        PlayerData.Flood f = d.flood;
        String norm = normalize(message);
        long last = f.lastMessageTime;
        boolean duplicate = !norm.isEmpty() && norm.equals(f.lastMessage);
        f.lastMessage = norm;
        f.lastMessageTime = now;
        long rate = f.chat.add(now);
        if (!active(p, d, CheckType.SPAM)) return false;

        CheckConfig cc = s.check(CheckType.SPAM);
        StringBuilder why = new StringBuilder();
        if (rate > cc.integer("max-messages", 5)) why.append(rate).append(" messages in 5 seconds");
        else if (last > 0L && now - last < cc.millis("min-delay-ms", 350L)) why.append("messages ").append(now - last).append(" ms apart");
        if (duplicate && now - last < cc.millis("duplicate-window-ms", 30_000L)) {
            f.duplicates++;
            if (f.duplicates >= cc.integer("max-duplicates", 2)) {
                if (why.length() > 0) why.append(", ");
                why.append("repeated the same message ").append(f.duplicates + 1).append(" times");
            }
        } else if (!duplicate) {
            f.duplicates = 0;
        }
        if (why.length() == 0) {
            f.spamBuffer = Math.max(0.0, f.spamBuffer - 0.25);
            return false;
        }
        f.spamBuffer += 1.0;
        Msg.error(p, cc.str("warning", "Please slow down - your message was not sent."));
        if (f.spamBuffer > cc.num("buffer", 1.0) * sens(s, CheckType.SPAM, d)) {
            f.spamBuffer = 0.0;
            flag(p, d, CheckType.SPAM, 1.0, why.toString());
        }
        return s.mode.cancels && cc.cancel;
    }

    private static String label(String commandLine) {
        String c = commandLine.startsWith("/") ? commandLine.substring(1) : commandLine;
        int sp = c.indexOf(' ');
        if (sp >= 0) c = c.substring(0, sp);
        c = c.toLowerCase(Locale.ROOT);
        int colon = c.indexOf(':');
        return colon >= 0 ? c.substring(colon + 1) : c;
    }

    /**
     * PlayerCommandPreprocessEvent.
     *
     * @return true when the command should be blocked
     */
    public boolean onCommand(Player p, String commandLine) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null) return false;
        Settings s = plugin.settings();
        long now = System.currentTimeMillis();
        String label = label(commandLine);
        // staff moderation applies even while the checks are switched off
        if (d.frozen && !p.hasPermission("mcguard.staff") && !s.freezeAllowedCommands.contains(label)) {
            Msg.error(p, "You cannot use commands while frozen.");
            return true;
        }
        if (d.mutedUntil > now && s.muteBlockedCommands.contains(label)) {
            Msg.raw(p, muteMessage(s, d, now));
            return true;
        }
        if (!s.enabled) return false;
        if (plugin.flood().hit(p, d, FloodType.COMMAND)) return true;
        long rate = d.flood.commands.add(now);
        if (!active(p, d, CheckType.SPAM)) return false;
        CheckConfig cc = s.check(CheckType.SPAM);
        int max = cc.integer("max-commands", 8);
        if (rate <= max) return false;
        d.flood.spamBuffer += 1.0;
        if (d.flood.spamBuffer > cc.num("buffer", 1.0) * sens(s, CheckType.SPAM, d)) {
            d.flood.spamBuffer = 0.0;
            flag(p, d, CheckType.SPAM, 1.0, rate + " commands in 5 seconds");
        }
        Msg.error(p, cc.str("warning", "Please slow down - your message was not sent."));
        return s.mode.cancels && cc.cancel;
    }

    /** Tab completion requests (may be async). */
    public boolean onTabComplete(Player p) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        return d != null && plugin.flood().hit(p, d, FloodType.TAB);
    }

    // ================================================================== exploits

    private boolean exploit(Player p, PlayerData d, String detail) {
        Settings s = plugin.settings();
        CheckConfig cc = s.check(CheckType.EXPLOIT);
        if (!active(p, d, CheckType.EXPLOIT)) return false;
        boolean cancel = flag(p, d, CheckType.EXPLOIT, 2.0, detail);
        return cancel || cc.flag("always-block", true);
    }

    /**
     * PlayerEditBookEvent.
     *
     * @return true when the edit should be cancelled
     */
    public boolean onBook(Player p, List<String> pages, String title) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null || !plugin.settings().enabled) return false;
        if (plugin.flood().hit(p, d, FloodType.BOOK)) return true;
        CheckConfig cc = plugin.settings().check(CheckType.EXPLOIT);
        int maxPages = cc.integer("max-book-pages", 100);
        int maxChars = cc.integer("max-page-chars", 1024);
        if (pages.size() > maxPages) return exploit(p, d, "book with " + pages.size() + " pages");
        long total = 0L;
        for (String page : pages) {
            int len = page == null ? 0 : page.length();
            if (len > maxChars) return exploit(p, d, "book page with " + len + " characters");
            total += len;
        }
        if (total > cc.integer("max-book-chars", 32_768)) return exploit(p, d, "book with " + total + " characters");
        if (title != null && title.length() > cc.integer("max-title-chars", 32)) {
            return exploit(p, d, "book title with " + title.length() + " characters");
        }
        return false;
    }

    /** SignChangeEvent; returns true to cancel. */
    public boolean onSign(Player p, String[] lines) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null || !plugin.settings().enabled) return false;
        if (plugin.flood().hit(p, d, FloodType.SIGN)) return true;
        int max = plugin.settings().check(CheckType.EXPLOIT).integer("max-sign-line", 90);
        for (String line : lines) {
            if (line != null && line.length() > max) return exploit(p, d, "sign line with " + line.length() + " characters");
        }
        return false;
    }

    /** InventoryCreativeEvent; returns true to cancel. */
    public boolean onCreativeItem(Player p, ItemStack item) {
        if (item == null) return false;
        PlayerData d = plugin.players().get(p.getUniqueId());
        if (d == null || !plugin.settings().enabled) return false;
        CheckConfig cc = plugin.settings().check(CheckType.EXPLOIT);
        int bytes = Compat.itemBytes(item);
        int maxBytes = cc.integer("max-item-bytes", 32_768);
        if (bytes > maxBytes) return exploit(p, d, "creative item of " + bytes + " bytes");
        int maxLevel = cc.integer("max-enchant-level", 255);
        try {
            for (Map.Entry<Enchantment, Integer> e : item.getEnchantments().entrySet()) {
                if (e.getValue() != null && e.getValue() > maxLevel) {
                    return exploit(p, d, "creative item with enchantment level " + e.getValue());
                }
            }
        } catch (Throwable ignored) {
            // unreadable meta is not an exploit by itself
        }
        if (item.getAmount() > Math.max(64, item.getMaxStackSize())) {
            return exploit(p, d, "creative stack of " + item.getAmount());
        }
        return false;
    }

    // ================================================================== freeze and mute

    public void freeze(Player target, PlayerData d, String reason, String by) {
        d.frozen = true;
        d.freezeReason = reason == null || reason.isEmpty() ? "investigation" : reason;
        d.freezeAt = target.getLocation().clone();
        d.flood.lastReminder = 0L;
        Msg.raw(target, Text.color(plugin.settings().freezeMessage.replace("{reason}", d.freezeReason).replace("{staff}", by)));
        plugin.alerts().staff("&b" + by + " &7froze &f" + d.name + " &8(" + Text.sanitize(d.freezeReason, 60) + ")",
                AlertService.PERM_ALERTS);
    }

    public void unfreeze(Player target, PlayerData d, String by) {
        d.frozen = false;
        d.freezeAt = null;
        if (target != null) Msg.ok(target, "You are no longer frozen.");
        plugin.alerts().staff("&b" + by + " &7unfroze &f" + d.name, AlertService.PERM_ALERTS);
    }

    /** True when the player may not act (frozen): listeners cancel interactions with it. */
    public boolean frozen(Player p) {
        PlayerData d = plugin.players().get(p.getUniqueId());
        return d != null && d.frozen;
    }

    /** Per-player timer: freeze reminders. */
    public void tick(Player p, PlayerData d, long now) {
        if (!d.frozen) return;
        int every = plugin.settings().freezeReminderSeconds;
        if (every <= 0 || now - d.flood.lastReminder < every * 1000L) return;
        d.flood.lastReminder = now;
        String msg = Text.color(plugin.settings().freezeMessage.replace("{reason}", d.freezeReason).replace("{staff}", "staff"));
        Msg.raw(p, msg);
        Compat.actionBar(p, msg);
    }

    /** Runs the configured commands when a frozen player logs out. */
    public void onQuit(Player p, PlayerData d) {
        if (!d.frozen) return;
        plugin.alerts().staff("&c" + d.name + " &7logged out while frozen &8(" + Text.sanitize(d.freezeReason, 60) + ")",
                AlertService.PERM_ALERTS);
        for (String cmd : plugin.settings().freezeQuitCommands) {
            if (cmd == null || cmd.trim().isEmpty()) continue;
            plugin.punishments().console(cmd.replace("{player}", d.name).replace("{reason}", d.freezeReason)
                    .replace("{uuid}", d.uuid.toString()));
        }
    }
}
