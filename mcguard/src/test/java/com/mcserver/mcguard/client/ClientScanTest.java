package com.mcserver.mcguard.client;

import com.mcserver.mcguard.McGuardTestBase;
import com.mcserver.mcguard.check.CheckType;
import com.mcserver.mcguard.data.PlayerData;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Join-time detection of hacked clients and single cheat mods. */
class ClientScanTest extends McGuardTestBase {

    /** minecraft:brand payload: VarInt length + UTF-8. */
    static byte[] brand(String brand) {
        byte[] b = brand.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int v = b.length;
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
        out.write(b, 0, b.length);
        return out.toByteArray();
    }

    private void sendBrand(PlayerMock p, String value) {
        server.getMessenger().dispatchIncomingMessage(p, "minecraft:brand", brand(value));
        ticks(3);
    }

    @Test
    void hackedClientBrandIsDetectedAndKickedOnJoin() {
        PlayerMock p = join("Cheater");
        PlayerData d = plugin.players().get(p.getUniqueId());
        sendBrand(p, "fabric/Meteor Client");
        assertTrue(d.client.mods.containsKey("Meteor Client"), d.client.mods.toString());
        assertTrue(d.vl(CheckType.CLIENTBRAND) > 0.0);
        assertFalse(p.isOnline(), "a Meteor Client user must be kicked");
        assertEquals(0, plugin.errors());
    }

    @Test
    void cheatModChannelIsFlagged() {
        PlayerMock p = join("Downloader");
        PlayerData d = plugin.players().get(p.getUniqueId());
        server.getPluginManager().callEvent(new PlayerRegisterChannelEvent(p, "wdl:control"));
        ticks(2);
        assertTrue(d.client.mods.containsKey("World Downloader"), d.client.mods.toString());
        assertTrue(d.vl(CheckType.CLIENTMODS) > 0.0);
        assertTrue(p.isOnline(), "world-downloader is set to flag, not kick");
    }

    @Test
    void vanillaClientIsLeftAlone() {
        PlayerMock p = join("Legit");
        PlayerData d = plugin.players().get(p.getUniqueId());
        sendBrand(p, "vanilla");
        ticks(80); // past the delayed join scan
        assertTrue(d.client.mods.isEmpty(), d.client.mods.toString());
        assertEquals(0.0, d.totalVl(), 1e-9);
        assertTrue(p.isOnline());
        assertEquals(0, plugin.errors());
    }

    @Test
    void observeModeAlertsButNeverKicks() {
        assertTrue(console("mcguard mode observe"));
        PlayerMock p = join("Watched");
        PlayerData d = plugin.players().get(p.getUniqueId());
        sendBrand(p, "LiquidBounce");
        assertTrue(d.client.mods.containsKey("LiquidBounce"), d.client.mods.toString());
        assertTrue(p.isOnline());
    }

    @Test
    void autokickOffKeepsThePlayerOnline() {
        assertTrue(console("mcguard config set punishments.autokick false"));
        PlayerMock p = join("Kept");
        sendBrand(p, "wurst");
        assertTrue(p.isOnline());
        assertTrue(plugin.staff().watching(p.getUniqueId()), "auto-watch puts flagged clients on the watch list");
    }

    @Test
    void signatureActionsCanBeChangedLive() {
        assertTrue(console("mcguard signatures action meteor-client allow"));
        PlayerMock p = join("Allowed");
        PlayerData d = plugin.players().get(p.getUniqueId());
        sendBrand(p, "meteor-client");
        assertTrue(p.isOnline());
        assertEquals(0.0, d.vl(CheckType.CLIENTBRAND), 1e-9);
    }

    @Test
    void knownClientBrandsMatchTheirSignature() {
        Map<String, String> brands = new LinkedHashMap<>();
        brands.put("fabric/meteor-client", "meteor-client");
        brands.put("Wurst", "wurst");
        brands.put("LiquidBounce", "liquidbounce");
        brands.put("ThunderHack", "thunderhack");
        brands.put("Aristois", "aristois");
        brands.put("vape", "other-clients");
        brands.put("lunarclient:v2.17", "lunar");
        for (Map.Entry<String, String> e : brands.entrySet()) {
            List<Signatures.Signature> hits = plugin.signatures().byBrand(e.getKey());
            assertTrue(hits.stream().anyMatch(s -> s.id.equals(e.getValue())), e.getKey() + " -> " + e.getValue() + " but got " + hits);
        }
        assertTrue(plugin.signatures().byBrand("vanilla").isEmpty());
        assertTrue(plugin.signatures().byBrand("fabric").stream().noneMatch(Signatures.Signature::isCheat));
    }

    @Test
    void malformedBrandIsAnExploit() {
        PlayerMock p = join("Crasher");
        PlayerData d = plugin.players().get(p.getUniqueId());
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 300; i++) huge.append('x');
        sendBrand(p, huge.toString());
        assertTrue(d.vl(CheckType.EXPLOIT) > 0.0);
        assertEquals(0, plugin.errors());
    }
}
