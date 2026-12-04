package com.mcserver.mcguard.util;

import com.mcserver.mcguard.McGuardPlugin;
import org.bukkit.command.CommandSender;

/** Chat output helpers. Messages use '&' colour codes. */
public final class Msg {

    private Msg() { }

    public static String prefix() {
        McGuardPlugin p = McGuardPlugin.instance();
        return p == null || p.settings() == null ? Text.color("&8[&bMcGuard&8] &7") : p.settings().prefix;
    }

    public static void send(CommandSender to, String message) {
        to.sendMessage(prefix() + Text.color(message));
    }

    public static void raw(CommandSender to, String message) {
        to.sendMessage(Text.color(message));
    }

    public static void error(CommandSender to, String message) {
        to.sendMessage(prefix() + Text.color("&c" + message));
    }

    public static void ok(CommandSender to, String message) {
        to.sendMessage(prefix() + Text.color("&a" + message));
    }

    public static void header(CommandSender to, String title) {
        to.sendMessage(Text.color("&8&m        &r &b&l" + title + " &8&m        "));
    }

    public static void kv(CommandSender to, String key, Object value) {
        to.sendMessage(Text.color(" &7" + key + "&8: &f") + value);
    }

    public static void line(CommandSender to, String text) {
        to.sendMessage(Text.color(" &8- &7") + Text.color(text));
    }
}
