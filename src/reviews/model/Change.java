package reviews.model;

import com.google.gson.JsonObject;
import com.intellij.diff.util.Side;
import static reviews.model.Json.*;

public record Change(String type, String path, String oldPath, String since, String until, String contentId, boolean executable) {
    public static Change read(JsonObject item, String since, String until, boolean compareContent) {
        String path = str(object(item, "path"), "toString");
        String old = item.has("srcPath") ? str(object(item, "srcPath"), "toString") : "";
        return new Change(str(item, "type"), path, old.isEmpty() ? path : old, since, until,
            compareContent ? str(item, "contentId") : "", compareContent && "true".equals(str(item, "executable")));
    }

    // A copy introduces a new file without removing its source.
    public String origin() { return type.equals("MOVE") ? oldPath : path; }

    public boolean sameFile(Change before) {
        if (type.equals("DELETE") || before.type.equals("DELETE")) return type.equals(before.type);
        return path.equals(before.path) && !contentId.isEmpty() && contentId.equals(before.contentId)
            && executable == before.executable;
    }

    // Rider shows the removed side on the left.
    public Side side(JsonObject anchor) {
        return "FROM".equals(str(anchor, "fileType")) || "REMOVED".equals(str(anchor, "lineType")) ||
            "DELETE".equals(type) ? Side.LEFT : Side.RIGHT;
    }

    // An anchor belongs to one comparison. A range thread never matches the full PR or another range.
    public boolean matches(JsonObject anchor) {
        if ("true".equals(str(anchor, "orphaned"))) return false;
        if ("RANGE".equals(str(anchor, "diffType"))) {
            if (since.isEmpty() || !since.equals(str(anchor, "fromHash")) ||
                !until.equals(str(anchor, "toHash"))) return false;
        } else if (!since.isEmpty() && side(anchor) == Side.LEFT) return false;
        String anchored = str(anchor, "path");
        return anchored.equals(path) || side(anchor) == Side.LEFT && anchored.equals(oldPath);
    }
}
