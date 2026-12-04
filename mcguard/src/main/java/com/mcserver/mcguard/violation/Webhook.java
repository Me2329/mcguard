package com.mcserver.mcguard.violation;

import com.mcserver.mcguard.McGuardPlugin;
import com.mcserver.mcguard.config.Settings;
import com.mcserver.mcguard.platform.TaskHandle;
import com.mcserver.mcguard.util.Json;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Discord-compatible webhook. Lines are queued and sent as one embed every few
 * seconds so a flag storm can never hit Discord's rate limit.
 */
public final class Webhook {

    private final McGuardPlugin plugin;
    private final ConcurrentLinkedQueue<String> queue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger queued = new AtomicInteger();
    private volatile HttpClient client;
    private volatile String lastResult = "never sent";
    private TaskHandle task = TaskHandle.NONE;

    public Webhook(McGuardPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        task.cancel();
        task = plugin.scheduler().asyncTimer(this::flush, 3000L, 3000L);
    }

    public void stop() {
        task.cancel();
    }

    public void queue(String line) {
        Settings s = plugin.settings();
        if (!s.webhookEnabled || s.webhookUrl == null || s.webhookUrl.isEmpty()) return;
        if (queued.get() > 200) return;
        queue.add(line);
        queued.incrementAndGet();
    }

    private void flush() {
        if (queue.isEmpty()) return;
        List<String> lines = new ArrayList<>();
        int chars = 0;
        String l;
        while ((l = queue.peek()) != null && chars + l.length() < 3800 && lines.size() < 25) {
            queue.poll();
            queued.decrementAndGet();
            lines.add(l);
            chars += l.length() + 1;
        }
        if (!lines.isEmpty()) post(String.join("\n", lines), 0xE74C3C);
    }

    /** Sends immediately (used by /mcguard webhook test). @return true when the request was dispatched */
    public boolean test(String by) {
        Settings s = plugin.settings();
        if (s.webhookUrl == null || s.webhookUrl.isEmpty()) return false;
        plugin.scheduler().async(() -> post(":white_check_mark: McGuard webhook test by " + by, 0x2ECC71));
        return true;
    }

    private void post(String description, int color) {
        Settings s = plugin.settings();
        String url = s.webhookUrl;
        if (url == null || !url.startsWith("https://")) return;
        String body = "{\"username\":" + Json.quote(s.webhookUser) + ",\"embeds\":[{\"title\":\"McGuard\",\"description\":"
                + Json.quote(description) + ",\"color\":" + color + "}]}";
        try {
            if (client == null) client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "McGuard-Webhook")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> res = client.send(req, HttpResponse.BodyHandlers.ofString());
            lastResult = "HTTP " + res.statusCode();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            lastResult = "interrupted";
        } catch (Exception e) {
            lastResult = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    public String lastResult() {
        return lastResult;
    }

    public int pending() {
        return queued.get();
    }
}
