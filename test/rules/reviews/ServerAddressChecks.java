package reviews;

import java.util.*;

final class ServerAddressChecks {
    static void run() throws Exception {
        assert Bitbucket.server("https://example.org/stash/").equals("https://example.org/stash");
        for (String invalid : List.of("http://example.org", "https://a@example.org", "https://example.org/?token")) {
            try { Bitbucket.server(invalid); throw new AssertionError(invalid); }
            catch (IllegalArgumentException expected) { }
        }
    }
}
