package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardTestBase;
import com.mcserver.mcguard.check.CheckType;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Writes build/docs/commands.md and build/docs/reference.json from the live
 * command registry and check list, so the README and wiki are generated from
 * what the plugin really registers.
 */
class CommandReferenceTest extends McGuardTestBase {

    private static String json(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> {
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        return b.append('"').toString();
    }

    /** Text cell: pipes and angle brackets escaped. */
    private static String md(String s) {
        return code(s).replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Inside a code span entities are shown literally, so only the table pipe is escaped. */
    private static String code(String s) {
        return s.replace("|", "\\|");
    }

    @Test
    void writesTheCommandReference() throws IOException {
        McGuardCommand cmd = (McGuardCommand) plugin.getCommand("mcguard").getExecutor();
        Map<String, List<Sub>> byCategory = new LinkedHashMap<>();
        for (Sub s : cmd.subs()) byCategory.computeIfAbsent(s.category, k -> new ArrayList<>()).add(s);

        StringBuilder out = new StringBuilder();
        out.append("# McGuard command reference\n\n")
                .append("Generated from the plugin's command registry: ").append(cmd.count())
                .append(" commands. Aliases: `/mcguard`, `/mcg`, `/anticheat`.\n\n")
                .append("Levels: **view** = `mcguard.use`, **staff** = `mcguard.staff`, **admin** = `mcguard.admin`. ")
                .append("Every command also has its own node `mcguard.command.<path>` (spaces become dots).\n");
        StringBuilder js = new StringBuilder("{\n  \"count\": ").append(cmd.count()).append(",\n  \"commands\": [\n");
        boolean first = true;
        for (Map.Entry<String, List<Sub>> e : byCategory.entrySet()) {
            out.append("\n## ").append(e.getKey()).append(" (").append(e.getValue().size()).append(")\n\n")
                    .append("| Command | Level | What it does |\n|---|---|---|\n");
            for (Sub s : e.getValue()) {
                String usage = s.usage.isEmpty() ? "" : " " + s.usage;
                out.append("| `/mcguard ").append(code(s.path + usage)).append("` | ")
                        .append(s.level.name().toLowerCase(java.util.Locale.ROOT)).append(" | ")
                        .append(md(s.description)).append(" |\n");
                if (!first) js.append(",\n");
                first = false;
                js.append("    {\"category\": ").append(json(s.category))
                        .append(", \"path\": ").append(json(s.path))
                        .append(", \"usage\": ").append(json(s.usage))
                        .append(", \"level\": ").append(json(s.level.name().toLowerCase(java.util.Locale.ROOT)))
                        .append(", \"description\": ").append(json(s.description)).append('}');
            }
        }
        js.append("\n  ],\n  \"checks\": [\n");
        CheckType[] checks = CheckType.values();
        for (int i = 0; i < checks.length; i++) {
            CheckType t = checks[i];
            js.append("    {\"id\": ").append(json(t.id))
                    .append(", \"name\": ").append(json(t.display))
                    .append(", \"category\": ").append(json(t.category.name().toLowerCase(java.util.Locale.ROOT)))
                    .append(", \"weight\": ").append(t.defaultWeight)
                    .append(", \"description\": ").append(json(t.description)).append('}')
                    .append(i + 1 < checks.length ? ",\n" : "\n");
        }
        js.append("  ]\n}\n");

        Path dir = Path.of("build", "docs");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("commands.md"), out, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("reference.json"), js, StandardCharsets.UTF_8);
        assertTrue(Files.size(dir.resolve("commands.md")) > 10_000);
    }
}
