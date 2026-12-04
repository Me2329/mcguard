package com.mcserver.mcguard;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.fail;

/** Boots a mock 1.21 Paper server with the real plugin loaded from its own plugin.yml. */
public abstract class McGuardTestBase {

    protected ServerMock server;
    protected McGuardPlugin plugin;

    @BeforeEach
    protected void startServer() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(McGuardPlugin.class);
        ticks(1);
    }

    @AfterEach
    protected void stopServer() {
        MockBukkit.unmock();
    }

    protected PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        ticks(2);
        return p;
    }

    protected void ticks(int n) {
        server.getScheduler().performTicks(n);
    }

    /** Runs a console command and waits until any work it handed to other threads has finished. */
    protected boolean console(String command) {
        boolean ok = server.dispatchCommand(server.getConsoleSender(), command);
        settle();
        return ok;
    }

    /**
     * Ticks until every command task McGuard handed to another thread has run.
     * (MockBukkit's waitAsyncTasksFinished() is not used: it cancels every
     * repeating task, which would stop the plugin's own monitors.)
     */
    protected void settle() {
        long deadline = System.currentTimeMillis() + 10_000L;
        ticks(1);
        while (plugin.pendingTasks() > 0) {
            if (System.currentTimeMillis() > deadline) {
                fail(plugin.pendingTasks() + " command task(s) still running after 10 s");
            }
            try {
                Thread.sleep(1L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                fail("interrupted while waiting for command tasks");
            }
            ticks(1);
        }
    }
}
