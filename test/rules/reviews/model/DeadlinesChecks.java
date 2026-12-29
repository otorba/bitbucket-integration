package reviews.model;

import java.time.LocalDate;
import java.util.List;

public final class DeadlinesChecks {
    public static void run() {
        whenDescriptionIdentifiesOneDeadline_returnsThatDate();
        whenDateIsInvalidOrAmbiguous_leavesDeadlineUnset();
    }

    private static void whenDescriptionIdentifiesOneDeadline_returnsThatDate() {
        // Arrange
        var expected = LocalDate.of(2026, 12, 28);
        for (String text : List.of("**Deadline**\n28.12.26", "2026-12-28", "срок 28 декабря 2026",
                "Due: December 28, 2026", "```2020-01-01``` 28/12/2026", "01.01.2020\nDeadline: 28-12-26")) {
            // Act
            var deadline = Deadline.parse(text);

            // Assert
            assert expected.equals(deadline) : text;
        }
    }

    private static void whenDateIsInvalidOrAmbiguous_leavesDeadlineUnset() {
        // Arrange
        for (String text : List.of("31.02.2026", "v0.12.23", "02.03.2026 and 03.04.2026")) {
            // Act
            var deadline = Deadline.parse(text);

            // Assert
            assert deadline == null : text;
        }
    }
}
