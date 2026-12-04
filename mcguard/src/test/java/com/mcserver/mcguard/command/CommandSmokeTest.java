package com.mcserver.mcguard.command;

import com.mcserver.mcguard.McGuardTestBase;
import com.mcserver.mcguard.network.BanStore;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs every registered subcommand - bare and with arguments taken from its own
 * tab completion - as the console and as an operator, and requires that none of
 * them hits an internal error.
 */
class CommandSmokeTest extends McGuardTestBase {

    private int targets;

    private McGuardCommand command() {
        return (McGuardCommand) plugin.getCommand("mcguard").getExecutor();
    }

    @Test
    void registersWellOverOneHundredCommands() {
        McGuardCommand cmd = command();
        assertTrue(cmd.count() >= 200, "only " + cmd.count() + " commands");
        Set<String> paths = new HashSet<>();
        for (Sub s : cmd.subs()) {
            assertTrue(paths.add(s.path), "duplicate " + s.path);
            assertFalse(s.description.isEmpty(), s.path);
        }
    }

    @Test
    void everyCommandRunsWithoutInternalErrors() {
        McGuardCommand cmd = command();
        PlayerMock admin = join("StaffAdmin");
        admin.setOp(true);
        PlayerMock target = freshTarget();
        for (Sub sub : cmd.subs()) {
            for (CommandSender sender : List.of(server.getConsoleSender(), admin)) {
                if (!target.isOnline()) target = freshTarget();
                dispatch(sender, sub.path);
                if (!target.isOnline()) target = freshTarget();
                dispatch(sender, sub.path + " " + String.join(" ", sampleArgs(sub, sender, target.getName())));
            }
            assertEquals(0, plugin.errors(), "internal error in /mcguard " + sub.path);
            resetNetworkState();
        }
        ticks(100);
        assertEquals(0, plugin.errors(), "internal errors while running commands");
    }

    @Test
    void tabCompletesEveryCommandPath() {
        McGuardCommand cmd = command();
        PlayerMock admin = join("StaffAdmin");
        admin.setOp(true);
        for (Sub sub : cmd.subs()) {
            String[] tokens = sub.path.split(" ");
            String[] typed = new String[tokens.length];
            System.arraycopy(tokens, 0, typed, 0, tokens.length - 1);
            typed[tokens.length - 1] = "";
            List<String> out = cmd.onTabComplete(admin, plugin.getCommand("mcguard"), "mcguard", typed);
            assertTrue(out.contains(tokens[tokens.length - 1]), sub.path + " not suggested, got " + out);
        }
    }

    private PlayerMock freshTarget() {
        PlayerMock p = join("Target" + (targets++));
        assertTrue(p.isOnline(), "could not join a test player");
        return p;
    }

    private void dispatch(CommandSender sender, String line) {
        server.dispatchCommand(sender, "mcguard " + line.trim());
        settle();
    }

    /** Builds plausible arguments from each argument's own completions. */
    private List<String> sampleArgs(Sub sub, CommandSender sender, String player) {
        List<String> out = new ArrayList<>();
        for (Arg a : sub.args) {
            String v;
            if (a == Arg.PLAYER || a == Arg.OFFLINE) {
                v = player;
            } else if (a == Arg.TEXT) {
                v = "smoke-test";
            } else if (a == Arg.NUMBER) {
                v = "3";
            } else {
                Collection<String> values = a.values(plugin, sender, out.toArray(new String[0]));
                v = "1";
                for (String s : values) {
                    if (!s.isEmpty() && !s.endsWith(":")) {
                        v = s;
                        break;
                    }
                }
            }
            out.add(v);
        }
        return out;
    }

    /** Attack mode, lockdown, bans and firewall rules would refuse the next test player. */
    private void resetNetworkState() {
        plugin.configs().setValue("network.lockdown", false);
        plugin.configs().setValue("network.attack-mode", "auto");
        plugin.configs().setValue("enabled", true);
        plugin.attack().forceEnd();
        plugin.firewall().clear(false);
        for (BanStore.Ban b : new ArrayList<>(plugin.bans().list())) plugin.bans().remove(b.target());
    }
}
