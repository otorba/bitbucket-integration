package reviews.bitbucket;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

import reviews.model.Pull;
import static reviews.model.Json.*;

public final class ServerSettings {
    private final String prefix, requiredField, validationField, validationOption;
    private final Set<String> types, tested;
    private final Map<String, Integer> ranks = new HashMap<>();
    final boolean jira;
    public final long fileCacheBytes, reviewCacheBytes, comparisonCacheBytes;
    public final int cachedReviews;
    final String fields;

    public static ServerSettings load(String server) throws IOException {
        var path = Path.of(System.getProperty("user.home"), ".config", "bitbucket-reviews", "servers.json");
        try (var reader = Files.newBufferedReader(path)) {
            var servers = JsonParser.parseReader(reader).getAsJsonObject();
            return new ServerSettings(object(servers, server));
        } catch (NoSuchFileException absent) {
            return new ServerSettings(new JsonObject());
        } catch (JsonParseException | IllegalStateException | IllegalArgumentException | ArithmeticException | UnsupportedOperationException | ClassCastException e) {
            throw new IOException("Check the server profile in " + path + " and refresh.", e);
        }
    }

    private ServerSettings(JsonObject profile) {
        cachedReviews = (int) limit(profile, "cachedReviews", 10);
        reviewCacheBytes = limit(profile, "reviewCacheMiB", 16) << 20;
        comparisonCacheBytes = limit(profile, "comparisonCacheMiB", 8) << 20;
        fileCacheBytes = limit(profile, "fileCacheMiB", 32) << 20;
        prefix = str(profile, "versionPrefix");
        jira = "true".equals(str(profile, "jira"));
        types = names(profile, "qaTypes");
        tested = names(profile, "testedStatuses");
        requiredField = str(profile, "testRequiredField");
        validationField = str(profile, "validationField");
        validationOption = str(profile, "validationOption");
        if (validationField.isBlank() != validationOption.isBlank())
            throw new IllegalArgumentException("Specify both validationField and validationOption");
        var query = new StringJoiner(",").add("status").add("issuetype").add("priority");
        for (String field : List.of(requiredField, validationField)) {
            if (field.isEmpty()) continue;
            if (!field.matches("[a-zA-Z0-9_]+")) throw new IllegalArgumentException("Invalid Jira field");
            query.add(field);
        }
        fields = query.toString();
        int rank = 0;
        for (var level : array(profile, "priorities")) {
            for (String name : lower(level.getAsString()).split("\\|")) ranks.put(name.strip(), rank);
            rank++;
        }
    }

    private static long limit(JsonObject profile, String key, int fallback) {
        if (!profile.has(key)) return fallback;
        int value = profile.get(key).getAsBigDecimal().intValueExact();
        if (value < 0 || value > 512) throw new IllegalArgumentException(key);
        return value;
    }

    private static String lower(String s) { return s.toLowerCase(Locale.ROOT); }

    private static Set<String> names(JsonObject profile, String key) {
        var result = new HashSet<String>();
        for (var value : array(profile, key)) {
            String name = lower(value.getAsString().strip());
            if (!name.isEmpty()) result.add(name);
        }
        return result;
    }

    void apply(Pull p, JsonObject issue) {
        boolean matches = p.target.startsWith(prefix);
        if (!prefix.isEmpty()) p.version = matches ? p.target.substring(prefix.length()) : "Other";
        if (!jira || p.issue.isEmpty()) return;
        if (issue != null) {
            p.priority = str(object(issue, "priority"), "name");
            p.priorityRank = ranks.getOrDefault(lower(p.priority), Integer.MAX_VALUE);
        }
        if (!matches || types.isEmpty() && requiredField.isEmpty()) return;
        String type = issue == null ? "" : lower(str(object(issue, "issuetype"), "name"));
        if (type.isEmpty()) {
            p.qa = "QA unknown";
        } else if (types.contains(type) || !requiredField.isEmpty() && !array(issue, requiredField).isEmpty()) {
            var status = object(issue, "status");
            boolean ready = tested.contains(str(status, "id")) || tested.contains(lower(str(status, "name"))) ||
                !validationField.isEmpty() && validationOption.equals(str(object(issue, validationField), "id"));
            p.qa = ready ? "Tested" : "Test required";
        }
    }
}
