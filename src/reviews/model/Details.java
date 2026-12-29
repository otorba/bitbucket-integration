package reviews.model;

import com.google.gson.JsonObject;
import java.util.List;

// Authored PRs leave files and commits null until requested. Empty lists are loaded results.
public record Details(Pull pull, String from, String to, List<Change> files, List<JsonObject> threads, List<String> commits, String build,
               boolean linearSinceReview) {}
