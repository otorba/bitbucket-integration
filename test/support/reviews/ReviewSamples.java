package reviews;

import com.google.gson.JsonParser;
import reviews.model.Pull;

final class ReviewSamples {
    static final String REQUEST = """
        {"id":42,"state":"OPEN","title":"Review plan","description":"Deadline: 12.02.2027","createdDate":1000,
         "fromRef":{"displayId":"topic/DEMO-123-plan","latestCommit":"head","repository":{"slug":"fork","project":{"key":"DEV"}}},
         "toRef":{"displayId":"train/blue","latestCommit":"target","repository":{"slug":"repo","project":{"key":"DEMO"}}},
         "author":{"user":{"displayName":"Alex"}},
         "reviewers":[{"user":{"name":"alice","slug":"alice-slug","displayName":"Alice"},"status":"UNAPPROVED","lastReviewedCommit":"old"},
                      {"user":{"name":"bob","slug":"bob"},"status":"APPROVED"}],
         "properties":{"commentCount":2,"openTaskCount":1}}
        """;
    static final String CHANGE = """
        {"fromHash":"mergebase","toHash":"head","isLastPage":true,"values":[
         {"type":"MOVE","path":{"toString":"doc/new #1.md"},"srcPath":{"toString":"old.md"}},
         {"type":"ADD","path":{"toString":"plan.md"}},{"type":"DELETE","path":{"toString":"old.md"}}]}
        """;
    static final String THREAD = """
        {"isLastPage":true,"values":[{"action":"COMMENTED","commentAction":"ADDED",
          "commentAnchor":{"path":"plan.md","line":2},"comment":{"id":17,"version":3,"text":"Question\\n\\n*[:sparkles: Generated note]*","author":{"displayName":"Bob"},
          "comments":[{"id":18,"text":"Yes :robot:","author":{"displayName":"Alice"},
            "properties":{"reactions":[
              {"emoticon":{"shortcut":"thumbsup","url":"https://invalid.example/icon"},"users":[{"name":"bob","displayName":"Bob <img src=x>"},{"slug":"ALICE"}]},
              {"emoticon":{"shortcut":"heart"},"users":[{"name":"bob"}]},
              {"emoticon":{"shortcut":"<img src=x>"},"users":[{"name":"bob"}]},
              {"emoticon":{"shortcut":"rocket"},"users":[{"name":"alice"}]}]}}]}}]}
        """;
    static final String MINE = REQUEST.replace("\"displayName\":\"Alex\"", "\"slug\":\"ALICE\"")
        .replace("\"name\":\"alice\",\"slug\":\"alice-slug\"", "\"name\":\"casey\",\"slug\":\"casey\"");

    static Pull samplePull(String json) {
        return new Pull(JsonParser.parseString(json).getAsJsonObject(), "alice");
    }
}
