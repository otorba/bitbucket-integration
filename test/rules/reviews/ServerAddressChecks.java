package reviews;

import java.util.*;
import reviews.bitbucket.Bitbucket;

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
        for (String address : List.of("http://example.org", "https://a@example.org", "https://example.org/?token")) {
            // Arrange
            Checks.Action connect = () -> Bitbucket.server(address);

            // Act
            var failure = Checks.rejection(IllegalArgumentException.class, connect);

            // Assert
            assert failure.getMessage().contains("HTTPS server URL") : address;
        }
    }
}
