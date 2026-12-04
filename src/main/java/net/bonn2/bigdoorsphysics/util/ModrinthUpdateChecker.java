package net.bonn2.bigdoorsphysics.util;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

import javax.net.ssl.HttpsURLConnection;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class ModrinthUpdateChecker {

    private static final String SLUG = "bigdoorsphysics";

    public static void check(@NotNull JavaPlugin plugin) {
        SchedulerUtil.runAsync(plugin, () -> {
            try {
                HttpsURLConnection connection = (HttpsURLConnection) URI
                        .create("https://api.modrinth.com/v2/project/" + SLUG + "/version")
                        .toURL()
                        .openConnection();
                connection.setRequestProperty("Accept", "application/json");
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(5000);

                JsonArray versions;
                try (InputStream responseStream = connection.getInputStream()) {
                    versions = new GsonBuilder().create().fromJson(
                            new String(responseStream.readAllBytes(), StandardCharsets.UTF_8),
                            JsonArray.class
                    );
                }
                if (versions == null || versions.isEmpty()) {
                    return;
                }

                JsonObject latestVersionJson = versions.get(0).getAsJsonObject();
                String currentRaw = plugin.getPluginMeta().getVersion().split("-")[0];
                String latestRaw = latestVersionJson.get("version_number").getAsString().split("-")[0];

                List<Integer> currentVersion = parseVersion(currentRaw);
                List<Integer> latestVersion = parseVersion(latestRaw);
                if (currentVersion.size() < 3 || latestVersion.size() < 3) {
                    return;
                }

                if (latestVersion.get(0) > currentVersion.get(0)
                        || (latestVersion.get(1) > currentVersion.get(1) && Objects.equals(latestVersion.get(0), currentVersion.get(0)))
                        || (latestVersion.get(2) > currentVersion.get(2) && Objects.equals(latestVersion.get(0), currentVersion.get(0)) && Objects.equals(latestVersion.get(1), currentVersion.get(1)))) {
                    plugin.getLogger().warning("An update is available " + plugin.getPluginMeta().getVersion() + " -> " + latestVersionJson.get("version_number").getAsString());
                    plugin.getLogger().warning("Latest Changelog:\n" +
                            latestVersionJson.get("name").getAsString() +
                            "\n" +
                            latestVersionJson.get("changelog").getAsString() +
                            "\n\nGet it here: https://modrinth.com/plugin/" +
                            SLUG +
                            "/version/" +
                            latestVersionJson.get("version_number").getAsString()
                    );
                }
            } catch (IOException | NumberFormatException exception) {
                plugin.getLogger().warning("Failed to check for updates: " + exception.getMessage());
            }
        });
    }

    private static List<Integer> parseVersion(String version) {
        List<Integer> parts = new ArrayList<>(3);
        for (String part : version.split("\\.")) {
            parts.add(Integer.valueOf(part));
        }
        return parts;
    }
}
