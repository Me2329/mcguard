package com.mcserver.mcguard.command;

import java.util.Locale;

/** One subcommand: a path of literal words, its arguments and its handler. */
public final class Sub {

    /** VIEW needs mcguard.staff; ADMIN needs mcguard.admin. Either can also be granted per command. */
    public enum Level { VIEW, ADMIN }

    @FunctionalInterface
    public interface Handler {
        void run(Ctx c);
    }

    public final String path;
    public final String[] tokens;
    public final String usage;
    public final String description;
    public final String category;
    public final Level level;
    public final Arg[] args;
    public final Handler handler;
    public final String permission;
    boolean playerOnly;

    Sub(String category, String path, String usage, Level level, String description, Handler handler, Arg... args) {
        this.category = category;
        this.path = path.toLowerCase(Locale.ROOT);
        this.tokens = this.path.split(" ");
        this.usage = usage == null ? "" : usage;
        this.level = level;
        this.description = description;
        this.handler = handler;
        this.args = args;
        this.permission = "mcguard.command." + this.path.replace(' ', '.');
    }

    /** Only players can run it (it needs the sender's location or inventory). */
    public Sub playerOnly() {
        this.playerOnly = true;
        return this;
    }

    public String line() {
        return "/mcguard " + path + (usage.isEmpty() ? "" : " " + usage);
    }
}
