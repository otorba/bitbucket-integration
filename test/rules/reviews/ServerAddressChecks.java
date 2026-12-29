package reviews;

import java.util.*;

final class ServerAddressChecks {
    static void run() throws Exception {
        whenServerHasTrailingSlash_preservesContextPath();
        whenAddressIsUnsafe_rejectsServer();
    }

    private static void whenServerHasTrailingSlash_preservesContextPath() throws Exception {
        // Arrange
        String url = "https://example.org/stash/";

        // Act
        var server = Bitbucket.server(url);

        // Assert
        assert server.equals("https://example.org/stash");
    }

    private static void whenAddressIsUnsafe_rejectsServer() throws Exception {
        for (String invalid : List.of("http://example.org", "https://a@example.org", "https://example.org/?token")) {
            // Arrange
            String address = invalid;

            // Act
            var failure = Checks.rejection(IllegalArgumentException.class, () -> Bitbucket.server(address));

            // Assert
            assert failure.getMessage().contains("HTTPS server URL") : address;
        }
    }
}
