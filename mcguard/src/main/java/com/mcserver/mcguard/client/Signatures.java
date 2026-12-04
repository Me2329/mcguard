package com.mcserver.mcguard.client;

import com.mcserver.mcguard.McGuardPlugin;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * The client signature database ({@code plugins/McGuard/signatures.yml}):
 * brands, plugin channels, translation keys and keybinds of hacked clients,
 * single cheat mods, detection hiders and harmless mods.
 */
public final class Signatures {

    /** What happens when a signature matches. Ordered from mildest to harshest. */
    public enum Action {
        ALLOW, INFO, WATCH, FLAG, KICK, BAN;

        public static Action parse(String s, Action def) {
            if (s == null) return def;
            try {
                return valueOf(s.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return def;
            }
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public static final class Signature {
        public final String id;
        public final String name;
        public final String category;
        public volatile Action action;
        public final List<Pattern> brands;
        public final List<Pattern> channels;
        public final List<String> channelGlobs;
        public final List<String> keys;
        public final List<String> keybinds;
        public final List<String> features;
        public final String note;

        Signature(String id, String name, String category, Action action, List<Pattern> brands, List<Pattern> channels,
                  List<String> channelGlobs, List<String> keys, List<String> keybinds, List<String> features, String note) {
            this.id = id;
            this.name = name;
            this.category = category;
            this.action = action;
            this.brands = brands;
            this.channels = channels;
            this.channelGlobs = channelGlobs;
            this.keys = keys;
            this.keybinds = keybinds;
            this.features = features;
            this.note = note;
        }

        /** Hacked clients and cheat mods, as opposed to hiders, harmless mods and loaders. */
        public boolean isCheat() {
            return category.equals("client") || category.equals("hack");
        }

        public boolean matchesBrand(String brand) {
            if (brand == null || brand.isEmpty()) return false;
            for (Pattern p : brands) {
                if (p.matcher(brand).find()) return true;
            }
            return false;
        }

        public boolean matchesChannel(String channel) {
            if (channel == null) return false;
            for (Pattern p : channels) {
                if (p.matcher(channel).matches()) return true;
            }
            return false;
        }

        /** Probe entry (a translation key, or {@code kb:} + keybind id) belongs to this signature. */
        public boolean matchesProbe(String entry) {
            if (entry.startsWith(KEYBIND_PREFIX)) return keybinds.contains(entry.substring(KEYBIND_PREFIX.length()));
            return keys.contains(entry);
        }
    }

    /** Probe entries starting with this are keybind ids, not translation keys. */
    public static final String KEYBIND_PREFIX = "kb:";

    private final McGuardPlugin plugin;
    private final File file;
    private volatile List<Signature> all = Collections.emptyList();
    private final List<String> warnings = new ArrayList<>();

    public Signatures(McGuardPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "signatures.yml");
    }

    public File file() {
        return file;
    }

    /** (Re)loads the database, writing the default file first if there is none. */
    public synchronized void load() {
        warnings.clear();
        if (!file.exists()) {
            try {
                plugin.saveResource("signatures.yml", false);
            } catch (Throwable t) {
                warnings.add("could not write the default signatures.yml: " + t.getMessage());
            }
        }
        YamlConfiguration y = file.exists() ? YamlConfiguration.loadConfiguration(file) : defaults();
        all = Collections.unmodifiableList(parse(y));
    }

    /** Replaces the file with the bundled defaults and reloads it. */
    public synchronized boolean reset() {
        try (InputStream in = plugin.getResource("signatures.yml")) {
            if (in == null) return false;
            Files.copy(in, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            warnings.add("could not reset signatures.yml: " + e.getMessage());
            return false;
        }
        load();
        return true;
    }

    private YamlConfiguration defaults() {
        try (InputStream in = plugin.getResource("signatures.yml")) {
            if (in == null) return new YamlConfiguration();
            try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                return YamlConfiguration.loadConfiguration(r);
            }
        } catch (IOException e) {
            return new YamlConfiguration();
        }
    }

    private List<Signature> parse(YamlConfiguration y) {
        List<Signature> out = new ArrayList<>();
        ConfigurationSection root = y.getConfigurationSection("signatures");
        if (root == null) {
            warnings.add("signatures.yml has no 'signatures' section");
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;
            String name = s.getString("name", id);
            String category = s.getString("category", "hack").toLowerCase(Locale.ROOT);
            Action action = Action.parse(s.getString("action"), Action.FLAG);
            List<Pattern> brands = new ArrayList<>();
            for (String b : s.getStringList("brands")) {
                try {
                    brands.add(Pattern.compile(b, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
                } catch (PatternSyntaxException e) {
                    warnings.add(id + ": bad brand pattern '" + b + "' (" + e.getDescription() + ")");
                }
            }
            List<String> globs = new ArrayList<>(s.getStringList("channels"));
            List<Pattern> channels = new ArrayList<>();
            for (String g : globs) channels.add(glob(g));
            out.add(new Signature(id.toLowerCase(Locale.ROOT), name, category, action, Collections.unmodifiableList(brands),
                    Collections.unmodifiableList(channels), Collections.unmodifiableList(globs),
                    Collections.unmodifiableList(new ArrayList<>(s.getStringList("keys"))),
                    Collections.unmodifiableList(new ArrayList<>(s.getStringList("keybinds"))),
                    Collections.unmodifiableList(new ArrayList<>(s.getStringList("features"))),
                    s.getString("note", "")));
        }
        return out;
    }

    /** "fabric-*:*" -> a case-insensitive regex where only * is special. */
    static Pattern glob(String g) {
        StringBuilder b = new StringBuilder();
        for (String part : g.split("\\*", -1)) {
            if (b.length() > 0) b.append(".*");
            b.append(Pattern.quote(part));
        }
        return Pattern.compile(b.toString(), Pattern.CASE_INSENSITIVE);
    }

    public List<Signature> all() {
        return all;
    }

    public List<String> warnings() {
        synchronized (this) {
            return new ArrayList<>(warnings);
        }
    }

    public Signature get(String id) {
        if (id == null) return null;
        String k = id.toLowerCase(Locale.ROOT);
        for (Signature s : all) {
            if (s.id.equals(k)) return s;
        }
        return null;
    }

    public List<Signature> byBrand(String brand) {
        List<Signature> out = new ArrayList<>();
        for (Signature s : all) {
            if (s.matchesBrand(brand)) out.add(s);
        }
        return out;
    }

    public List<Signature> byChannel(String channel) {
        List<Signature> out = new ArrayList<>();
        for (Signature s : all) {
            if (s.matchesChannel(channel)) out.add(s);
        }
        return out;
    }

    public List<Signature> byProbe(String entry) {
        List<Signature> out = new ArrayList<>();
        for (Signature s : all) {
            if (s.matchesProbe(entry)) out.add(s);
        }
        return out;
    }

    /** Every translation key and keybind ({@code kb:} prefixed) to probe, cheats first. */
    public List<String> probeEntries() {
        Set<String> out = new LinkedHashSet<>();
        for (int pass = 0; pass < 2; pass++) {
            for (Signature s : all) {
                if (s.isCheat() != (pass == 0)) continue;
                out.addAll(s.keys);
                for (String k : s.keybinds) out.add(KEYBIND_PREFIX + k);
            }
        }
        return new ArrayList<>(out);
    }

    /** Changes a signature's action and writes it back to the file. */
    public synchronized boolean setAction(String id, Action action) {
        Signature s = get(id);
        if (s == null) return false;
        s.action = action;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        String path = "signatures." + s.id + ".action";
        if (y.getConfigurationSection("signatures." + s.id) == null) {
            // the id was written in a different case in the file
            ConfigurationSection root = y.getConfigurationSection("signatures");
            if (root != null) {
                for (String k : root.getKeys(false)) {
                    if (k.equalsIgnoreCase(s.id)) path = "signatures." + k + ".action";
                }
            }
        }
        y.set(path, action.id());
        try {
            y.save(file);
        } catch (IOException e) {
            warnings.add("could not save signatures.yml: " + e.getMessage());
            return false;
        }
        return true;
    }

    public int size() {
        return all.size();
    }
}
