package reviews.discussion;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

public final class Emoji {
    private static final Pattern SHORTCUT = Pattern.compile("[a-zA-Z0-9_+-]{1,40}");
    private static final Map<String, String> GLYPHS = new LinkedHashMap<>();
    static {
        GLYPHS.put("thumbsup", "👍");
        GLYPHS.put("thumbsdown", "👎");
        GLYPHS.put("heart", "❤️");
        GLYPHS.put("tada", "🎉");
        GLYPHS.put("rocket", "🚀");
        GLYPHS.put("eyes", "👀");
        GLYPHS.put("smile", "😄");
        GLYPHS.put("joy", "😂");
        GLYPHS.put("wink", "😉");
        GLYPHS.put("thinking", "🤔");
        GLYPHS.put("sweat_smile", "😅");
        GLYPHS.put("sunglasses", "😎");
        GLYPHS.put("clap", "👏");
        GLYPHS.put("pray", "🙏");
        GLYPHS.put("muscle", "💪");
        GLYPHS.put("fire", "🔥");
        GLYPHS.put("100", "💯");
        GLYPHS.put("star", "⭐");
        GLYPHS.put("white_check_mark", "✅");
        GLYPHS.put("x", "❌");
        GLYPHS.put("warning", "⚠️");
        GLYPHS.put("bug", "🐛");
        GLYPHS.put("bulb", "💡");
        GLYPHS.put("robot", "🤖");
        GLYPHS.put("sparkles", "✨");
        GLYPHS.put("ok_hand", "👌");
        GLYPHS.put("wave", "👋");
        GLYPHS.put("laughing", "😆");
        GLYPHS.put("confused", "😕");
        GLYPHS.put("sob", "😭");
    }

    static boolean validShortcut(String name) {
        return GLYPHS.containsKey(name) || SHORTCUT.matcher(name).matches();
    }

    public static String glyph(String name) {
        return switch (name) {
            case "+1" -> "👍";
            case "-1" -> "👎";
            default -> {
                var glyph = GLYPHS.get(name);
                yield glyph == null ? ":" + name + ":" : glyph;
            }
        };
    }

    static void forEach(BiConsumer<String, String> accept) { GLYPHS.forEach(accept); }
}
