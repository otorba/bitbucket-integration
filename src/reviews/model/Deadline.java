package reviews.model;

import java.time.*;
import java.time.format.TextStyle;
import java.util.*;
import java.util.regex.*;

final class Deadline {
    private static final Map<String, Integer> MONTHS = new HashMap<>();
    static {
        for (var month : Month.values()) {
            for (var language : List.of(Locale.ENGLISH, Locale.forLanguageTag("ru"))) {
                for (var style : List.of(TextStyle.FULL, TextStyle.FULL_STANDALONE, TextStyle.SHORT)) {
                    String name = month.getDisplayName(style, language).toLowerCase(Locale.ROOT).replace(".", "");
                    MONTHS.put(name, month.getValue());
                    MONTHS.put(name.substring(0, 3), month.getValue());
                }
            }
        }
        MONTHS.put("sept", 9);
    }

    private static final Pattern CODE = Pattern.compile("(?s)```.*?```|!?\\[([^]\\n]*)]\\([^)]*\\)|<[^>]*>|[*_`~]");
    private static final Pattern KEY = Pattern.compile("(?iu)\\b(?:dead[- ]?line|dedline|deadl[iy]n[e]?|due(?: date)?|срок|дедлайн)\\b");
    private static final String MONTH = "(" + String.join("|", MONTHS.keySet()) + ")";
    private static final Pattern DATE = Pattern.compile(
        "(?<![0-9])(?:(\\d{4}|\\d{1,2})[./-](\\d{1,2})[./-](\\d{4}|\\d{2})|" +
        "(?:(\\d{1,2})[ ./-]*" + MONTH + "|" + MONTH + "[ ./-]+(\\d{1,2}))[., /-]+(\\d{4}|\\d{2}))(?![0-9a-zA-Z])");

    static LocalDate parse(String description) {
        String text = CODE.matcher(description.toLowerCase(Locale.ROOT)).replaceAll("$1");
        var dates = DATE.matcher(text);
        LocalDate best = null, single = null;
        int score = Integer.MAX_VALUE, count = 0;
        while (dates.find()) {
            boolean numeric = dates.group(1) != null;
            boolean iso = numeric && dates.group(1).length() == 4;
            String year = dates.group(numeric ? (iso ? 1 : 3) : 8);
            String day = dates.group(numeric ? (iso ? 3 : 1) : dates.group(4) == null ? 7 : 4);
            int month = numeric ? Integer.parseInt(dates.group(2)) :
                MONTHS.getOrDefault(dates.group(dates.group(4) == null ? 6 : 5), 0);
            if (month == 0 || day.length() > 2) continue;
            LocalDate date;
            try {
                date = LocalDate.of(Integer.parseInt(year) + (year.length() == 2 ? 2000 : 0), month, Integer.parseInt(day));
            } catch (DateTimeException invalid) {
                continue;
            }
            if (date.getYear() < 2000 || date.getYear() > 2099) continue;
            count++;
            boolean shortYear = numeric && year.length() == 2;
            if (!shortYear) single = date;
            var keys = KEY.matcher(text).region(Math.max(0, dates.start() - 132), Math.min(text.length(), dates.end() + 132));
            while (keys.find()) {
                int start = keys.end() <= dates.start() ? keys.end() : dates.end();
                int end = keys.end() <= dates.start() ? dates.start() : keys.start();
                if (end < start || end - start > 120) continue;
                String gap = text.substring(start, end);
                int lines = (int) gap.chars().filter(c -> c == '\n').count();
                if (shortYear && lines > 1) continue;
                int cost = gap.length() + 50 * lines - (lines == 0 && gap.contains(":") ? 20 : 0);
                if (cost < score) {
                    score = cost;
                    best = date;
                }
            }
        }
        return best != null ? best : count == 1 ? single : null;
    }
}
